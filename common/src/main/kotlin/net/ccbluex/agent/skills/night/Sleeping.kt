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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.walkTo
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gather.mine
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.lookAbout
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.item.ItemTags
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs

/**
 * Sleeps through the night in [bed] when that is a bed within 64 blocks, else in a carried one it places where it
 * stands; in the evening it waits by the bed and lies down as soon as it is dark, before others' beds skip the night.
 * With [takeBack] it takes the bed along again in the morning. A bed it placed but could not lie down in goes back
 * into the inventory. It walls itself in with the bed only beside it: a bed it could not get to left it walled in in
 * a cave six blocks off. The bed it slept in, or null when it had none or the night did not pass there, as with
 * monsters near.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.sleepThroughNight(bed: BlockPos?, takeBack: Boolean): BlockPos? {
    val player = body.player
    if (!body.level.environment(player.blockPosition()).canSleep) return null
    val near = bed?.takeIf {
        body.level.getBlockState(it).`is`(BlockKind.BED) && it.closerToCenterThan(player.position(), 64.0)
    }
    val placed = if (near == null) placeBed() ?: return null else null
    placed?.let { listener.step("placed bed at ${it.toShortString()}") }
    val slept = near ?: placed ?: return null
    if (!body.level.isDarkOutside && body.level.isEvening) {
        reach(slept)
        val random = ThreadLocalRandom.current()
        val evening = ticks
        while (player.isAlive && !body.level.isDarkOutside && body.level.isEvening &&
            ticks - evening < body.level.dayTicks
        ) {
            lookAbout(random) { body.level.isDarkOutside || !body.level.isEvening }
        }
    }
    if (!sleepIn(slept) && !(slept.closerToCenterThan(player.position(), 3.0) && sleepWalledIn(slept))) {
        listener.step("could not sleep at ${slept.toShortString()}")
        placed?.let { mine(it, forDrops = false) }
        return null
    }
    listener.step("slept at ${slept.toShortString()}")
    if (takeBack) {
        waitTicks(10)
        if (!mine(slept, forDrops = false)) listener.step("could not take the bed at ${slept.toShortString()} back")
    }
    return slept
}

/**
 * Lies down in [bed] and sleeps until the player wakes, at most [limitTicks], a day by default; false when the game did
 * not let it lie down, as by day or with monsters near, or it woke in the night: no morning came within five seconds,
 * neither a bright sky nor a jump of the clock, as a storm may go on. Using a bed also sets the respawn point there.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.sleepIn(bed: BlockPos, limitTicks: Int = maxOf(200, body.level.dayTicks)): Boolean {
    if (!body.level.getBlockState(bed).`is`(BlockKind.BED) || !body.level.environment(bed).canSleep) return false
    if (!useBlock(bed) { body.player.isSleeping }) return false
    var time = body.level.dayTime
    var isSkipped = false
    fun watchClock() {
        isSkipped = isSkipped || body.level.dayTime - time > 1000
        time = body.level.dayTime
    }
    tickUntil { ticks ->
        takeMovement()
        watchClock()
        !body.player.isSleeping || ticks >= limitTicks
    }
    return body.player.isSleeping || !tickConditional(100) {
        takeMovement()
        watchClock()
        isSkipped || !body.level.isDarkOutside
    }
}

/**
 * The night refused [bed] though it is dark, with monsters near, as in a cave behind the walls, also ones not in
 * sight: walls in the player and the bed and lies down again every few seconds, for at most half a minute, as a
 * monster may move off; whether it slept.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.sleepWalledIn(bed: BlockPos): Boolean {
    val level = body.level
    val player = body.player
    if (!level.isDarkOutside) return false
    val seen = level.getEntitiesOfClass(Mob::class.java, AABB(bed).inflate(8.0, 5.0, 8.0)) {
        it.isAlive && it is Enemy && !it.isNeutral
    }.size
    listener.step("may not rest at ${bed.toShortString()} with $seen monsters in sight, walls in")
    val feet = player.blockPosition()
    val room = listOf(feet, bed) + Direction.Plane.HORIZONTAL.map(bed::relative)
        .filter { level.getBlockState(it).`is`(BlockKind.BED) }
    wallIn(room)
    val random = ThreadLocalRandom.current()
    val since = ticks
    while (level.isDarkOutside && player.isAlive && ticks - since < 600) {
        lookAbout(random) { !level.isDarkOutside }
        if (sleepIn(bed)) return true
    }
    return false
}

/**
 * Places a carried bed on the ground next to the player, its head away from the player, else in a room it digs for
 * it at its feet and walls in, as in a tunnel, else on the nearest ground within 12 blocks with room for it; where
 * its foot is, or null when it carries none or found no room for both halves.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.placeBed(): BlockPos? {
    val inventory = body.player.inventory
    val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(ItemTags.BEDS) }
        ?: return null
    return placeBedBeside(slot) ?: placeBedInRoom(slot) ?: placeBedNearby(slot)
}

/**
 * Places the bed in carried [slot] at one of the [bedPlacements] beside the feet; where its foot is, or null when
 * none took it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Agent.placeBedBeside(slot: Int): BlockPos? {
    val stand = body.player.blockPosition()
    return bedPlacements(body.level, stand)
        .firstOrNull { (foot, direction) -> placeBedFacing(slot, stand, foot, direction) }
        ?.first
}

/**
 * Walks to the nearest ground within 12 blocks and 4 up or down where a bed fits beside the feet and places the bed
 * in carried [slot] there; where its foot is, or null when there is none or the walk did not get there.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.placeBedNearby(slot: Int): BlockPos? {
    val level = body.level
    val feet = body.player.blockPosition()
    val stand = (-12..12).flatMap { dx -> (-12..12).map { dz -> feet.offset(dx, 0, dz) } }
        .map { BlockPos(it.x, level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, it.x, it.z), it.z) }
        .filter {
            val below = it.below()
            abs(it.y - feet.y) <= 4 &&
                level.getBlockState(below).isFaceSturdy(level, below, Direction.UP) &&
                bedSpots(level, it).isNotEmpty()
        }
        .minByOrNull { it.distSqr(feet) }
    if (stand == null || goTo(Vec3.atBottomCenterOf(stand), 0.5) != Ending.ARRIVED) {
        listener.step("found no ground for its bed near ${feet.toShortString()}")
        return null
    }
    return placeBedBeside(slot)
}

/**
 * Where the foot of a bed placed from [feet] may go: one or two blocks off to a side, with the head beyond it, both
 * replaceable, dry and on firm ground.
 *
 * @agent claude-opus-5-5
 */
internal fun bedSpots(level: BlockGetter, feet: BlockPos): List<BlockPos> =
    bedPlacements(level, feet).map { it.first }

private fun bedPlacements(level: BlockGetter, feet: BlockPos): List<Pair<BlockPos, Direction>> {
    fun isFree(pos: BlockPos) = level.getBlockState(pos).canBeReplaced() && level.getFluidState(pos).isEmpty &&
        level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
    return Direction.Plane.HORIZONTAL.flatMap { direction -> (1..2).map { feet.relative(direction, it) to direction } }
        .filter { (foot, direction) -> isFree(foot) && isFree(foot.relative(direction)) }
}

/**
 * Digs a room for the bed in carried [slot] beside the feet, [bedRoom], places the bed in it and walls the player in
 * with it; where the bed's foot is, or null when there is no room to dig or a dig or the bed failed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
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
    if (!placeBedFacing(slot, feet, foot, direction)) {
        listener.step("could not place its bed at ${foot.toShortString()}")
        return null
    }
    wallIn(listOf(feet, foot, head))
    return foot
}

private suspend fun Agent.placeBedFacing(slot: Int, stand: BlockPos, foot: BlockPos, facing: Direction): Boolean {
    if (body.player.blockPosition() != stand) goTo(Vec3.atBottomCenterOf(stand), 0.3)
    val yaw = ViewRotation.fromVector(facing.unitVec3).yRot
    tickConditional(6) {
        takeMovement()
        body.look(ViewRotation(yaw, body.player.xRot), LookPurpose.AIM)
        abs(Mth.wrapDegrees(body.sentRotation.yRot - yaw)) < 15f
    }
    return placeBlock(slot, foot)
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
