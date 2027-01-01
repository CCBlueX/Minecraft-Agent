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

package net.ccbluex.agent.skills.dragon

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingBlockSlot
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.voidrescue.landInWater
import net.ccbluex.agent.tick.tickConditional
import kotlin.math.abs

/**
 * Nearest open ground block beside the obsidian pillar of [crystalPos] with clear headroom to pillar up.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.findPillarClimbSpot(crystalPos: BlockPos): BlockPos? {
    val level = body.level
    val groundY = body.player.blockY
    val candidates = ArrayList<Pair<Int, BlockPos>>()
    for (dir in Direction.Plane.HORIZONTAL) {
        for (dist in 2..4) {
            val base = BlockPos(crystalPos.x + dir.stepX * dist, groundY, crystalPos.z + dir.stepZ * dist)
            val floor = base.below()
            val solid = level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
            val clear = (0..(crystalPos.y - groundY).coerceAtLeast(2)).all { dy ->
                level.getBlockState(base.above(dy)).canBeReplaced()
            }
            if (solid && clear) candidates += dist to base
        }
    }
    val playerPos = body.player.blockPosition()
    return candidates
        .minWithOrNull(compareBy<Pair<Int, BlockPos>> { it.first }.thenBy { it.second.distSqr(playerPos) })
        ?.second
}

/**
 * Places a blast-absorbing block in front of the player's feet between them and [crystalPos].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placeCrystalBlastShield(crystalPos: BlockPos) {
    val feet = body.player.blockPosition()
    val toward = Vec3.atCenterOf(crystalPos).subtract(Vec3.atCenterOf(feet))
    val dir = if (abs(toward.x) >= abs(toward.z)) {
        if (toward.x >= 0.0) Direction.EAST else Direction.WEST
    } else {
        if (toward.z >= 0.0) Direction.SOUTH else Direction.NORTH
    }
    val shieldPos = feet.relative(dir)
    if (!body.level.getBlockState(shieldPos).canBeReplaced()) return
    val slot = body.player.inventory.buildingBlockSlot() ?: return
    placeBlock(slot, shieldPos)
}

/**
 * Steps off an obsidian pillar top away from [crystalPos] and lands in water.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.descendPillarSafely(crystalPos: BlockPos) {
    val playerPos = body.player.position()
    val away = Vec3(playerPos.x - (crystalPos.x + 0.5), 0.0, playerPos.z - (crystalPos.z + 0.5))
    val stepDir = if (away.lengthSqr() > 0.01) away.normalize() else Vec3(-1.0, 0.0, 0.0)
    val edge = playerPos.add(stepDir.scale(2.5))
    tickConditional(20) {
        if (!body.player.isAlive || !body.player.onGround()) return@tickConditional true
        val move = getDirectionalInputTowards(edge.subtract(body.player.position()), body.inputYRot)
        press(move, exact = false)
        false
    }
    if (!body.player.onGround()) {
        landInWater()
    }
}
