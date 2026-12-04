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

import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Enderman
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.navigation.walkTo
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.digStairsUp
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.buildingBlocks
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.math.Vec3
import java.util.Random
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.roundToInt

/**
 * Gets into shelter for the night: under a roof already, walled in there, or dug in where it stands or at the nearest
 * spot within 12 blocks whose ground allows it, else pillared up out of reach; false when none of it worked.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.shelter(): Boolean {
    val player = body.player
    val level = body.level
    val feet = player.blockPosition()
    val head = feet.above(2)
    if (level.getBlockState(head).isFaceSturdy(level, head, Direction.DOWN)) {
        wallIn(listOf(feet))
        return true
    }
    if (!mayDigIn(feet)) {
        val spot = (-12..12).flatMap { dx -> (-12..12).map { dz -> feet.offset(dx, 0, dz) } }
            .map { BlockPos(it.x, level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, it.x, it.z), it.z) }
            .filter(::mayDigIn)
            .minByOrNull { it.distSqr(feet) }
        if (spot == null || goTo(Vec3.atBottomCenterOf(spot), 0.5) != Ending.ARRIVED) {
            listener.step("found nowhere to dig in near ${feet.toShortString()}")
            return pillarIn()
        }
    }
    if (!digIn()) {
        listener.step("could not dig in at ${player.blockPosition().toShortString()}")
        return pillarIn()
    }
    listener.step("dug in at ${player.blockPosition().toShortString()}")
    return true
}

/**
 * Pillars two blocks up where it stands on carried blocks, out of reach of what walks, and walls itself in up there
 * as far as blocks beside it give something to place against; false when it carries too few blocks or the pillar
 * failed.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.pillarIn(): Boolean {
    val player = body.player
    val top = player.blockPosition().above(2)
    if (player.inventory.buildingBlocks() < 2) {
        listener.step("has too few blocks to pillar up at ${player.blockPosition().toShortString()}")
        return false
    }
    if (goTo(Vec3.atBottomCenterOf(top), 0.3) != Ending.ARRIVED || player.blockPosition() != top) {
        listener.step("could not pillar up to ${top.toShortString()}, standing at ${player.position()}")
        return false
    }
    wallIn(listOf(top))
    listener.step("pillared in at ${top.toShortString()}")
    return true
}

/**
 * Closes the open cells next to [room], feet cells each with the one above, with carried blocks, lowest first so each
 * wall stands on the one below; whether all are closed. A cell with nothing beside it to place against stays open.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.wallIn(room: List<BlockPos>): Boolean {
    val inventory = body.player.inventory
    navigator.walkTo(Vec3.atBottomCenterOf(body.player.blockPosition()), 0.2)
    val gaps = wallCells(body.level, room)
    val open = gaps.filter { gap ->
        val block = (0 until 36).firstOrNull { isBuildingBlock(inventory.getItem(it)) }
        block == null || !placeBlock(block, gap)
    }
    if (open.isNotEmpty()) listener.step("left ${open.size} of ${gaps.size} cells open walling in at ${open.first().toShortString()}")
    return open.isEmpty()
}

/**
 * The open cells next to [room], feet cells each with the one above, lowest first.
 *
 * @agent claude-opus-5-5
 */
internal fun wallCells(level: BlockGetter, room: List<BlockPos>): List<BlockPos> {
    val open = room.flatMap { listOf(it, it.above()) }.toSet()
    return open.flatMap { cell -> Direction.entries.map(cell::relative) }.distinct()
        .filter { it !in open && level.getBlockState(it).canBeReplaced() }
        .sortedBy { it.y }
}

/**
 * Waits out the night where it is as a person does, never standing dead still: it looks about, steps around and
 * digs its shelter out wider a cell at a time. Then it waits on until the hostile mobs within 24 blocks have burnt or
 * gone, for at most two minutes, as zombies burn longer in the shade and spiders and creepers not at all; an
 * enderman counts only while angry.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.waitForMorning() {
    val player = body.player
    val level = body.level
    val room = arrayListOf(player.blockPosition())
    val night = ticks
    while (player.isAlive && level.isDarkOutside && ticks - night < 12000) passTime(room)
    val dawn = ticks
    while (player.isAlive && ticks - dawn < 2400 && level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(24.0)) {
            it.isAlive && it is Enemy && (it !is Enderman || it.isCreepy)
        }.isNotEmpty()
    ) {
        passTime(room)
    }
}

/**
 * A few seconds of waiting in the shelter [room], the feet cells it has dug out: a look about, a step to another
 * cell, or a new cell dug out.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.passTime(room: MutableList<BlockPos>) {
    val random = ThreadLocalRandom.current()
    if (room.size < 4 && random.nextInt(4) == 0) {
        val cell = roomCells(body.level, room, navigator.options.breakableBlocks).randomOrNull()
        if (cell != null && dig(cell.above(), forDrops = false) && dig(cell, forDrops = false)) {
            room += cell
            listener.step("dug its shelter out to ${cell.toShortString()}")
            return
        }
    }
    if (room.size > 1 && random.nextInt(3) == 0) {
        val cell = room.filter { it != body.player.blockPosition() }.random()
        if (goTo(Vec3.atBottomCenterOf(cell), 0.3) != null) return
    }
    lookAbout(random)
}

/**
 * The cells next to the shelter [room] to dig out, each with the one above it: blocks [breakable] lets it dig quickly,
 * no fluid near and closed all round by blocks, so no monster gets in.
 *
 * @agent claude-opus-5-5
 */
internal fun roomCells(level: BlockGetter, room: List<BlockPos>, breakable: BreakableBlocks): List<BlockPos> {
    val open = room.flatMap { listOf(it, it.above()) }.toSet()
    return room.flatMap { cell -> Direction.Plane.HORIZONTAL.map(cell::relative) }.distinct().filter { cell ->
        val cells = listOf(cell.above(), cell)
        cell !in room && isSafeToDig(level, cells, cell.below()) && cells.all {
            val state = level.getBlockState(it)
            !state.isAir && breakable.isBreakable(state) && state.getDestroySpeed(level, it) in 0f..2f
        } && cells.flatMap { c -> Direction.entries.map(c::relative) }.all { it in open || it in cells || !level.getBlockState(it).isAir }
    }
}

/**
 * Turns to look somewhere else about it at a calm pace, in whole mouse steps, and looks there for a moment.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.lookAbout(random: Random) {
    val player = body.player
    val turn = 30f + random.nextFloat() * 120f
    val to = ViewRotation(player.yRot + if (random.nextBoolean()) turn else -turn, -20f + random.nextFloat() * 65f)
    val turning = Turning.eased(most = 12f)
    val step = body.viewStep
    fun steps(degrees: Float) = if (step > 0f) (degrees / step).roundToInt() * step else degrees
    val limit = 40 + random.nextInt(80)
    tickUntil { ticks ->
        takeMovement()
        val from = ViewRotation(player.yRot, player.xRot)
        val next = turning.turn(from, to, LookPurpose.VIEW)
        body.look(ViewRotation(from.yRot + steps(next.yRot - from.yRot), from.xRot + steps(next.xRot - from.xRot)), LookPurpose.VIEW)
        !player.isAlive || ticks >= limit
    }
}

/**
 * Digs three blocks straight down where it stands, first clearing grass or snow at its feet, which hides the ground
 * from the look, and closes the hole over its head with a block, one it carried or dug out, so no monster gets at it;
 * false when the ground there is not safe to dig into (fluids, a cave below,
 * blocks that fall), the navigator's options keep it from breaking them, or it has no block left. A walk out later
 * digs or builds its way up.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.digIn(): Boolean {
    val player = body.player
    // Fresh off a walk or a teleport it may still be in the air
    if (tickConditional(20) { takeMovement(); player.onGround() }) return false
    val inventory = player.inventory
    val top = player.blockPosition()
    val hole = (1..3).map { top.below(it) }
    if (!mayDigIn(top)) return false
    fun isIn(cell: BlockPos) = player.onGround() && player.blockPosition().y <= cell.y
    // Standing partly over a neighbour, the player would stay up on it once the hole opens; from the middle it drops
    navigator.walkTo(Vec3.atBottomCenterOf(top), 0.2)
    val plant = body.level.getBlockState(top)
    if (!plant.isAir && plant.canBeReplaced() && !dig(top, forDrops = false)) {
        listener.step("could not clear ${top.toShortString()} to dig in")
        return false
    }
    for (cell in hole) {
        if (!dig(cell, forDrops = false)) {
            listener.step("could not dig ${cell.toShortString()} to dig in")
            return false
        }
        if (tickConditional(20) { takeMovement(); isIn(cell) }) {
            listener.step("did not drop into ${cell.toShortString()}, standing at ${player.position()}")
            return false
        }
    }
    // What the hole gave is picked up on the way down
    tickConditional(10) { takeMovement(); (0 until 36).any { isBuildingBlock(inventory.getItem(it)) } }
    val block = (0 until 36).firstOrNull { isBuildingBlock(inventory.getItem(it)) }
    if (block == null) {
        listener.step("has no block to close the hole over its head")
        return false
    }
    if (!placeBlock(block, hole.first())) {
        listener.step("could not close the hole at ${hole.first().toShortString()}")
        return false
    }
    return true
}

/**
 * Whether the agent may dig in at [top]: [canDigIn], and the navigator's options let it break the hole's blocks.
 *
 * @agent claude-opus-5-5
 */
private fun Agent.mayDigIn(top: BlockPos): Boolean {
    val level = body.level
    val breakable = navigator.options.breakableBlocks
    return canDigIn(level, top) && (1..3).all { breakable.isBreakable(level.getBlockState(top.below(it))) }
}

/**
 * Whether the three cells under [top] can be dug as a shelter: solid, closed all round by blocks, no fluid next to
 * them, nothing that falls, and firm ground below; and no drop deeper than the hole within two blocks, as at a
 * ravine's or a cliff's edge, where the walls give way to the open or a knock sends it over.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public fun canDigIn(level: BlockGetter, top: BlockPos): Boolean {
    val hole = (1..3).map { top.below(it) }
    val floor = top.below(4)
    return hole.all { cell ->
        val state = level.getBlockState(cell)
        !state.isAir && state.fluidState.isEmpty && state.getDestroySpeed(level, cell) in 0f..2f &&
            !state.`is`(BlockKind.FALLING) && Direction.Plane.HORIZONTAL.all {
                level.getFluidState(cell.relative(it)).isEmpty && !level.getBlockState(cell.relative(it)).isAir
            }
    } && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) && level.getFluidState(floor).isEmpty &&
        (-2..2).all { dx -> (-2..2).all { dz -> hole.any { !level.getBlockState(it.offset(dx, 0, dz)).isAir } } }
}

/**
 * Digs and walks up to the surface over its feet: a walk first, and where that gets no higher, as with nothing to dig
 * stone with fast or build up with, a staircase dug by hand. Whether it stands on the surface.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.climbOut(): Boolean {
    val player = body.player
    var stalls = 0
    while (player.isAlive && stalls < 3) {
        val feet = player.blockPosition()
        val surface = body.level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, feet.x, feet.z)
        if (surface <= feet.y + 1) return true
        val ending = if (pickaxeTier() > 0) goTo(Vec3(feet.x + 0.5, surface.toDouble(), feet.z + 0.5), 1.5) else null
        if (player.blockPosition().y <= feet.y) {
            Direction.Plane.HORIZONTAL.firstOrNull { digStairsUp(it, surface - feet.y) > 0 }
        }
        listener.step("climbing out from ${feet.toShortString()} to y $surface: ${ending ?: "dug"} at ${player.blockPosition().toShortString()}")
        if (player.blockPosition().y > feet.y) stalls = 0 else stalls++
    }
    return false
}
