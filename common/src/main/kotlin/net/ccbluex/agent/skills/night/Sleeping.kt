/*
 * This file is part of Minecraft Agent (https://github.com/CCBlueX/Minecraft-Agent)
 *
 * Copyright (c) 2026 CCBlueX
 *
 * Minecraft Agent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Minecraft Agent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Minecraft Agent. If not, see <https://www.gnu.org/licenses/>.
 */

package net.ccbluex.agent.skills.night

import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.walkTo
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gather.mine
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.item.ItemTags
import java.util.concurrent.ThreadLocalRandom

/**
 * Sleeps through the night in [bed] when that is a bed within 64 blocks, else in a carried one it places where it
 * stands; with [takeBack] it takes the bed along again in the morning. A bed it placed but could not lie down in goes
 * back into the inventory. The bed it slept in, or null when it had none or the game did not let it lie down, as with
 * monsters near.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.sleepThroughNight(bed: BlockPos?, takeBack: Boolean): BlockPos? {
    val player = body.player
    val near = bed?.takeIf { body.level.getBlockState(it).`is`(BlockKind.BED) && it.closerToCenterThan(player.position(), 64.0) }
    val placed = if (near == null) placeBed() ?: return null else null
    placed?.let { listener.step("placed bed at ${it.toShortString()}") }
    val slept = near ?: placed ?: return null
    if (!sleepIn(slept) && !sleepWalledIn(slept)) {
        listener.step("could not sleep at ${slept.toShortString()}")
        placed?.let { mine(it, forDrops = false) }
        return null
    }
    listener.step("slept at ${slept.toShortString()}")
    if (takeBack) {
        // The server stands the player up a few ticks after it wakes; a dig before that is lost
        waitTicks(10)
        if (!mine(slept, forDrops = false)) listener.step("could not take the bed at ${slept.toShortString()} back")
    }
    return slept
}

/**
 * Lies down in [bed] and sleeps until the player wakes, at most [limitTicks]; false when the game did not let it lie
 * down, as by day or with monsters near. Using a bed also sets the respawn point there.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.sleepIn(bed: BlockPos, limitTicks: Int = 12000): Boolean {
    if (!body.level.getBlockState(bed).`is`(BlockKind.BED)) return false
    if (!useBlock(bed) { body.player.isSleeping }) return false
    tickUntil { ticks ->
        takeMovement()
        !body.player.isSleeping || ticks >= limitTicks
    }
    return true
}

/**
 * The night refused [bed] with monsters near, as in a cave behind the walls: walls in the player and the bed and lies
 * down again every few seconds until the game lets it or the night is over; whether it slept.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.sleepWalledIn(bed: BlockPos): Boolean {
    val level = body.level
    val player = body.player
    fun monsters() = level.getEntitiesOfClass(Mob::class.java, AABB(bed).inflate(8.0, 5.0, 8.0)) { it.isAlive && it is Enemy }.size
    if (!level.isDarkOutside || monsters() == 0) return false
    listener.step("may not rest at ${bed.toShortString()} with ${monsters()} monsters near, walls in")
    val feet = player.blockPosition()
    val room = listOf(feet, bed) + Direction.Plane.HORIZONTAL.map(bed::relative)
        .filter { level.getBlockState(it).`is`(BlockKind.BED) }
    wallIn(room)
    val random = ThreadLocalRandom.current()
    while (level.isDarkOutside && player.isAlive) {
        lookAbout(random)
        if (sleepIn(bed)) return true
    }
    return false
}

/**
 * Places a carried bed on the ground next to the player, its head away from the player, or in a room it digs for it
 * at its feet and walls in, as in a tunnel; where its foot is, or null when it carries none or there is no room for
 * both halves.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.placeBed(): BlockPos? {
    val inventory = body.player.inventory
    val slot = (0 until 36).firstOrNull { inventory.getItem(it).`is`(ItemTags.BEDS) } ?: return null
    val level = body.level
    val feet = body.player.blockPosition()
    fun isFree(pos: BlockPos) = level.getBlockState(pos).canBeReplaced() && level.getFluidState(pos).isEmpty &&
        level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
    for (direction in Direction.Plane.HORIZONTAL) {
        for (distance in 1..2) {
            val foot = feet.relative(direction, distance)
            if (!isFree(foot) || !isFree(foot.relative(direction))) continue
            if (placeBlock(slot, foot)) return foot
        }
    }
    return placeBedInRoom(slot)
}

/**
 * Digs a room for the bed in carried [slot] beside the feet, [bedRoom], places the bed in it and walls the player in
 * with it; where the bed's foot is, or null when there is no room to dig or a dig or the bed failed.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.placeBedInRoom(slot: Int): BlockPos? {
    val feet = body.player.blockPosition()
    val direction = bedRoom(body.level, feet, navigator.options.breakableBlocks)
    if (direction == null) {
        listener.step("found no room for its bed at ${feet.toShortString()}")
        return null
    }
    navigator.walkTo(Vec3.atBottomCenterOf(feet), 0.2)
    val foot = feet.relative(direction)
    val head = foot.relative(direction)
    for (cell in listOf(foot.above(), foot, head.above(), head)) {
        if (!dig(cell, forDrops = false)) {
            listener.step("could not dig ${cell.toShortString()} for its bed")
            return null
        }
    }
    if (!placeBlock(slot, foot)) {
        listener.step("could not place its bed at ${foot.toShortString()}")
        return null
    }
    wallIn(listOf(feet, foot, head))
    return foot
}

/**
 * The side of [feet] to dig a room for a bed into: two cells in a row, each with the one above, of blocks [breakable]
 * lets it dig and that dig quickly, safe to dig, on firm ground and open to at most three cells besides the feet,
 * which it walls up; null when no side has one.
 *
 * @agent claude-opus-5-5
 */
internal fun bedRoom(level: BlockGetter, feet: BlockPos, breakable: BreakableBlocks): Direction? =
    Direction.Plane.HORIZONTAL.firstOrNull { direction ->
        val floor = listOf(feet.relative(direction), feet.relative(direction, 2))
        val cells = floor.flatMap { listOf(it, it.above()) }
        val open = cells.toSet() + feet + feet.above()
        floor.all { isSafeToDig(level, listOf(it.above(), it), it.below()) } && cells.all {
            val state = level.getBlockState(it)
            !state.isAir && breakable.isBreakable(state) && state.getDestroySpeed(level, it) in 0f..3f
        } && cells.flatMap { cell -> Direction.entries.map(cell::relative) }.distinct()
            .count { it !in open && level.getBlockState(it).isAir } <= 3
    }
