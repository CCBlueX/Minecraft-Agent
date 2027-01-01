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

package net.ccbluex.agent.skills.voidrescue

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.recoverWaterInPlace
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items

private const val POUR_REACH = 4.2
private const val FALL_SPEED = -0.35
private const val SAFE_FALL = 3.5

/**
 * Ends a high fall unhurt: looks straight down, pours a carried water bucket just before the ground and scoops it back
 * up; whether it came down alive. False without a water bucket.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.landInWater(timeoutTicks: Int = 80): Boolean {
    val waterSlot = slotOfItem(Items.WATER_BUCKET) ?: return false
    var waterPlacedAt: BlockPos? = null
    try {
        val hotbar = hold(waterSlot)
        tickUntil { elapsed ->
            val player = body.player
            if (!player.isAlive || elapsed >= timeoutTicks) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation(player.yRot, 89.5f), LookPurpose.STEER)
            if (player.onGround() || (waterPlacedAt != null && player.isInWater)) return@tickUntil true
            if (waterPlacedAt == null) waterPlacedAt = pourUnderFall()
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
    val placed = waterPlacedAt ?: return body.player.onGround()
    recoverWaterInPlace(placed)
    return body.player.isAlive && (body.player.onGround() || body.player.isInWater)
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.pourUnderFall(): BlockPos? {
    val player = body.player
    val ground = groundBelow(body.level, player.blockPosition()) ?: return null
    if (player.eyePosition.y - (ground.y + 1.0) > POUR_REACH) return null
    sentHit(ground, Direction.UP) ?: return null
    if (!body.useItem(InteractionHand.MAIN_HAND)) return null
    body.swing(InteractionHand.MAIN_HAND)
    return ground.above()
}

/**
 * Whether [player] falls onto ground far enough below to be hurt.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun isFallingFar(player: Player): Boolean {
    if (player.onGround() || player.isInWater || player.isFallFlying) return false
    if (player.fallDistance >= SAFE_FALL) return true
    val feet = player.blockPosition()
    val ground = groundBelow(player.level(), feet) ?: return false
    return player.deltaMovement.y <= FALL_SPEED && feet.y - ground.y > SAFE_FALL
}

private fun groundBelow(level: BlockGetter, pos: BlockPos): BlockPos? =
    (1..64).map { pos.below(it) }.firstOrNull {
        level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) && level.getFluidState(it).isEmpty
    }
