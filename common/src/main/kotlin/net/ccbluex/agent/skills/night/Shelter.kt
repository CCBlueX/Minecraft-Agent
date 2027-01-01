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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.walkTo
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingBlocks
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.digStairsUp
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.lookAbout
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Enderman
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.entity.Player
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs

/**
 * Gets into shelter for the night: under a roof already, walled in there, or dug in where it stands or at the nearest
 * spot within 12 blocks whose ground allows it, else pillared up out of reach; false when none of it worked.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.shelter(): Boolean {
    val player = body.player
    val level = body.level
    val feet = player.blockPosition()
    val head = feet.above(2)
    if (level.getBlockState(head).isFaceSturdy(level, head, Direction.DOWN) && wallIn(listOf(feet))) {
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
 * Pillars two blocks up where it stands on carried blocks, out of reach of what walks; false when it carries too few
 * blocks or the pillar failed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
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
    listener.step("pillared in at ${top.toShortString()}")
    return true
}

/**
 * Closes the open cells next to [room], feet cells each with the one above, with carried blocks, lowest first so each
 * wall stands on the one below; whether all are closed. A cell with nothing beside it to place against stays open, one
 * a mob stands in is tried again.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.wallIn(room: List<BlockPos>): Boolean {
    navigator.walkTo(Vec3.atBottomCenterOf(body.player.blockPosition()), 0.2)
    val gaps = wallCells(body.level, room)
    var open = gaps
    for (round in 1..3) {
        open = open.filter { gap ->
            val block = sealingBlockSlot()
            block < 0 || !placeBlock(block, gap, walks = room.size > 1)
        }
        if (open.isEmpty() || !body.player.isAlive) break
    }
    if (open.isNotEmpty()) {
        listener.step("left ${open.size} of ${gaps.size} cells open walling in at ${open.first().toShortString()}")
    }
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
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.waitForMorning() {
    val player = body.player
    val level = body.level
    val room = arrayListOf(player.blockPosition())
    val night = ticks
    while (player.isAlive && level.isDarkOutside && ticks - night < Level.TICKS_PER_DAY / 2) passTime(room)
    val dawn = ticks
    while (player.isAlive && ticks - dawn < Level.TICKS_PER_DAY / 10 && hasDawnThreat(player, level)) {
        passTime(room)
    }
}

private fun hasDawnThreat(player: Player, level: Level): Boolean =
    level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(24.0)) { mob ->
        val pos = mob.blockPosition()
        val nearSurface = pos.y >= level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, pos.x, pos.z) - 2
        mob.isAlive && mob is Enemy && (mob !is Enderman || mob.isCreepy) &&
            abs(mob.y - player.y) <= 6.0 && nearSurface
    }.isNotEmpty()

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
 * @agent gemini-4-neon
 */
internal fun roomCells(level: BlockGetter, room: List<BlockPos>, breakable: BreakableBlocks): List<BlockPos> {
    val open = room.flatMap { listOf(it, it.above()) }.toSet()
    return room.flatMap { cell -> Direction.Plane.HORIZONTAL.map(cell::relative) }.distinct().filter { cell ->
        val cells = listOf(cell.above(), cell)
        val fast = cells.all {
            val state = level.getBlockState(it)
            !state.isAir && breakable.isBreakable(state) && state.getDestroySpeed(level, it) in 0f..2f
        }
        val enclosed = cells.flatMap { c -> Direction.entries.map(c::relative) }
            .all { it in open || it in cells || !level.getBlockState(it).canBeReplaced() }
        cell !in room && isSafeToDig(level, cells, cell.below()) && fast && enclosed
    }
}

/**
 * Digs three blocks straight down where it stands, first clearing grass or snow at its feet, which hides the ground
 * from the look, and closes the hole over its head with a block, one it carried or dug out, so no monster gets at it;
 * false when the ground there is not safe to dig into (fluids, a cave below, blocks that fall), the navigator's
 * options keep it from breaking them, or it has no block left. A walk out later digs or builds its way up.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.digIn(): Boolean {
    val player = body.player
    if (tickConditional(20) { takeMovement(); player.onGround() }) return false
    val top = player.blockPosition()
    val hole = (1..3).map { top.below(it) }
    if (!mayDigIn(top)) return false
    navigator.walkTo(Vec3.atBottomCenterOf(top), 0.2)
    val plant = body.level.getBlockState(top)
    if (!plant.isAir && plant.canBeReplaced() && !dig(top, forDrops = false)) {
        listener.step("could not clear ${top.toShortString()} to dig in")
        return false
    }
    return digHole(hole) && sealHoleTop(hole.first())
}

private suspend fun Agent.sealHoleTop(topCell: BlockPos): Boolean {
    val inventory = body.player.inventory
    tickConditional(10) {
        takeMovement()
        (0 until Inventory.INVENTORY_SIZE).any { isBuildingBlock(inventory.getItem(it)) }
    }
    val block = sealingBlockSlot()
    if (block < 0) {
        listener.step("has no block to close the hole over its head")
        return false
    }
    if (!placeBlock(block, topCell)) {
        listener.step("could not close the hole at ${topCell.toShortString()}")
        return false
    }
    return true
}

private suspend fun Agent.digHole(hole: List<BlockPos>): Boolean {
    val player = body.player
    for (cell in hole) {
        if (!dig(cell, forDrops = false)) {
            listener.step("could not dig ${cell.toShortString()} to dig in")
            return false
        }
        if (tickConditional(20) { takeMovement(); player.onGround() && player.blockPosition().y <= cell.y }) {
            listener.step("did not drop into ${cell.toShortString()}, standing at ${player.position()}")
            return false
        }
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
    return canDigIn(level, top, if (pickaxeTier() > 0) 3f else 2f) &&
        (1..3).all { breakable.isBreakable(level.getBlockState(top.below(it))) }
}

/**
 * Whether the three cells under [top] can be dug as a shelter: solid, closed all round by blocks, no fluid next to
 * them, nothing that falls, and firm ground below; and no drop deeper than the hole within two blocks, as at a
 * ravine's or a cliff's edge, where the walls give way to the open or a knock sends it over. None is harder than
 * [hardest]: 2 by hand, 3 with a pickaxe, which takes deepslate.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public fun canDigIn(level: BlockGetter, top: BlockPos, hardest: Float = 2f): Boolean {
    val hole = (1..3).map { top.below(it) }
    val floor = top.below(4)
    return hole.all { cell ->
        val state = level.getBlockState(cell)
        !state.isAir && state.fluidState.isEmpty && state.getDestroySpeed(level, cell) in 0f..hardest &&
            !state.`is`(BlockKind.FALLING) && Direction.Plane.HORIZONTAL.all { side ->
                val sidePos = cell.relative(side)
                level.getFluidState(sidePos).isEmpty && !level.getBlockState(sidePos).canBeReplaced()
            }
    } && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) && level.getFluidState(floor).isEmpty &&
        (-2..2).all { dx ->
            (-2..2).all { dz -> hole.any { !level.getBlockState(it.offset(dx, 0, dz)).canBeReplaced() } }
        }
}

/**
 * Digs and walks up to the surface over its feet: a walk first, and where that gets no higher, as with nothing to dig
 * stone with fast or build up with, a staircase dug a few steps at a time. Without a pickaxe it digs by hand only
 * within [handDepth] blocks of the surface, as stone by hand takes seconds a block; deeper it stops. Whether it
 * stands on the surface.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.climbOut(handDepth: Int = Int.MAX_VALUE): Boolean {
    val player = body.player
    var stalls = 0
    var heading: Direction? = null
    while (player.isAlive && stalls < 3) {
        val feet = player.blockPosition()
        val surface = body.level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, feet.x, feet.z)
        if (surface <= feet.y + 1) return true
        val hasPickaxe = pickaxeTier() > 0
        if (!hasPickaxe && surface - feet.y > handDepth) {
            listener.step(
                "has no pickaxe to climb out from ${feet.toShortString()}, " +
                    "${surface - feet.y} blocks under the surface",
            )
            return false
        }
        val canBuildOrDig = hasPickaxe || player.inventory.buildingBlocks() > 0
        val ending = if (canBuildOrDig) goTo(Vec3(feet.x + 0.5, surface.toDouble(), feet.z + 0.5), 1.5) else null
        if (player.blockPosition().y <= feet.y) {
            val directions = listOfNotNull(heading) + Direction.Plane.HORIZONTAL.filter { it != heading }
            heading = directions.firstOrNull { digStairsUp(it, minOf(surface - feet.y, 4)) > 0 } ?: heading
        }
        val now = player.blockPosition().toShortString()
        listener.step("climbing out from ${feet.toShortString()} to y $surface: ${ending ?: "dug"} at $now")
        if (player.blockPosition().y > feet.y) stalls = 0 else stalls++
    }
    return false
}
