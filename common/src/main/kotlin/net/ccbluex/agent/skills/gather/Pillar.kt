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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand

/**
 * Pillars straight up [height] blocks by jumping and placing carried building blocks directly beneath the player's
 * feet; true once the player stands at least [height] blocks higher.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.pillarUp(height: Int = 3): Boolean {
    if (height <= 0) return true
    val startY = body.player.blockY
    val targetY = startY + height
    val center = Vec3.atBottomCenterOf(body.player.blockPosition())
    if (body.player.position().distanceTo(center) > 0.25) {
        goTo(center, 0.2)
    }
    var placed = 0
    while (body.player.isAlive && body.player.blockY < targetY && placed < height + 2) {
        if (!pillarOneBlock()) break
        placed++
    }
    return body.player.blockY >= targetY
}

/**
 * Gets out of the ground: digs up through what is overhead and pillars after it, or takes a staircase or a few steps
 * aside where a fluid or loose blocks are above or the blocks ran out. Whether the player stands at the surface.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.climbToSurface(): Boolean {
    val player = body.player
    val sides = Direction.Plane.HORIZONTAL.toMutableList()
    repeat(depth() * 2) {
        if (!player.isAlive || depth() <= 0) return player.isAlive
        if (!digUp(player.blockPosition()) && Direction.Plane.HORIZONTAL.none { digStairsUp(it, 1) == 1 }) {
            val side = sides.firstOrNull { tunnelClear(it, 3) }
                ?: sides.takeIf { digShaft(LOWER) { true } > 0 }?.firstOrNull { tunnelClear(it, LOWER + 3) }
                ?: return false
            sides -= setOf(side, side.opposite)
            sides.addAll(0, listOf(side))
            sides += side.opposite
        }
    }
    return depth() <= 0
}

/**
 * Climbs back up its own shaft, a few levels at a time, until it gets along above the cave that closes it in, towards
 * [target] first. Whether it got along.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.climbAside(target: BlockPos): Boolean = (1..CLIMBS).any {
    val feet = body.player.blockPosition()
    digUp(feet) && Direction.Plane.HORIZONTAL.sortedBy { feet.relative(it).distSqr(target) }
        .any { side -> digTunnel(side, ASIDE) { true } >= LOWER }
}

/**
 * Tunnels towards [side] until the [height] cells over the feet are safe to open; whether it got along.
 */
private suspend fun Agent.tunnelClear(side: Direction, height: Int): Boolean =
    digTunnel(side, ASIDE) { cell -> !isSafeToOpen(body.level, (2..height).map(cell::above)) } > 0

/**
 * How many blocks the lowest ground beside the player rises above it, so a shaft open to the sky counts as well.
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.depth(): Int {
    val feet = body.player.blockPosition()
    return Direction.Plane.HORIZONTAL.minOf { side ->
        body.level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, feet.x + side.stepX, feet.z + side.stepZ)
    } - feet.y
}

private suspend fun Agent.digUp(feet: BlockPos): Boolean {
    if (buildingSlot() == null) return false
    val opened = (2..minOf(DIG_REACH, depth() + 1)).map(feet::above).takeWhile { cell ->
        val state = body.level.getBlockState(cell)
        state.canBeReplaced() && state.fluidState.isEmpty ||
            mayBreak(cell) && isSafeToOpen(body.level, listOf(cell)) && dig(cell, forDrops = false)
    }
    return opened.isNotEmpty() && pillarUp(opened.size)
}

private suspend fun Agent.pillarOneBlock(): Boolean {
    val slot = buildingSlot()
        ?: return false
    val level = body.level
    val placePos = body.player.blockPosition()
    val support = placePos.below()
    if (!level.getBlockState(placePos.above(2)).canBeReplaced()) return false
    var placed = false
    try {
        val hotbar = hold(slot)
        tickUntil { elapsed ->
            val player = body.player
            if (!player.isAlive || elapsed >= STEP_TICKS) return@tickUntil true
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation(player.yRot, 89f), LookPurpose.STEER)
            if (!level.getBlockState(placePos).canBeReplaced()) {
                placed = true
                takeMovement()
                return@tickUntil player.onGround() && player.blockY > placePos.y
            }
            press(Input.EMPTY.copy(jump = player.onGround() || player.deltaMovement.y > 0.0), exact = true)
            placeUnderFeet(placePos, support)
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return placed && !level.getBlockState(placePos).canBeReplaced()
}

private fun Agent.placeUnderFeet(placePos: BlockPos, support: BlockPos) {
    val player = body.player
    if (player.y < placePos.y + 1.01 || player.boundingBox.intersects(AABB(placePos))) return
    val hit = sentHit(support, Direction.UP) ?: return
    navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
    body.swing(InteractionHand.MAIN_HAND)
}

/**
 * The highest cell over the feet a player digs without a step up.
 */
private const val ASIDE = 12
private const val LOWER = 4
private const val CLIMBS = 4
private const val DIG_REACH = 5

private const val STEP_TICKS = 35
