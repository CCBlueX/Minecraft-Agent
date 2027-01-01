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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Player

private const val LAVA_MARGIN = 0.05
private const val SLIDE_TICKS = 2.5
private const val HOP_TICKS = 8.0

/**
 * Steers [player] back to the middle of its block before the walk touches lava, and hops nowhere near it.
 *
 * @agent claude-opus-5-6
 */
internal fun MovementKeys.keepFromLava(player: Player, step: Step, frameYRot: Float) {
    if (jump && !wantsJump(step, player) && player.meetsLava(HOP_TICKS)) jump = false
    if (!player.meetsLava(if (player.onGround()) SLIDE_TICKS else HOP_TICKS)) return
    val middle = Vec3.atBottomCenterOf(player.blockPosition())
    directionalInput = centerInput(player.position(), middle, frameYRot)
}

/**
 * Whether this player touches lava beside it within [ticks], which unlike a wall does not stop it.
 *
 * @agent claude-opus-5-6
 */
private fun Player.meetsLava(ticks: Double): Boolean {
    val ahead = deltaMovement.multiply(ticks, 0.0, ticks)
    val box = boundingBox.expandTowards(ahead).inflate(LAVA_MARGIN, 0.0, LAVA_MARGIN)
    return BlockPos.betweenClosed(
        BlockPos.containing(box.minX, box.minY, box.minZ),
        BlockPos.containing(box.maxX, box.maxY, box.maxZ),
    ).any { level().getFluidState(it).type == Fluid.LAVA }
}
