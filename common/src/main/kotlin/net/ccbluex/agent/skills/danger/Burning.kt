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

package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.pourBucket
import net.ccbluex.agent.skills.gather.recoverWaterInPlace
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items

/**
 * Whether any part of [player] is in lava.
 *
 * @agent claude-opus-5-6
 */
internal fun isInLava(player: Player): Boolean {
    val box = player.boundingBox
    return BlockPos.betweenClosed(
        BlockPos.containing(box.minX, box.minY, box.minZ),
        BlockPos.containing(box.maxX, box.maxY, box.maxZ),
    ).any { player.level().getFluidState(it).type == Fluid.LAVA }
}

/**
 * Climbs out of lava onto the nearest dry ground, then puts itself out with a carried water bucket; whether it lives.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.escapeLava(): Boolean {
    val player = body.player
    listener.step("getting out of the lava")
    tickUntil { ticks ->
        val ground = dryGround(body.level, player.blockPosition())
        takeMovement()
        if (ground != null) {
            val way = Vec3.atBottomCenterOf(ground).subtract(player.position())
            press(getDirectionalInputTowards(way, body.inputYRot).copy(jump = true), exact = true)
        }
        !player.isAlive || ticks >= 100 || !isInLava(player) && player.onGround()
    }
    putOutFire()
    return player.isAlive
}

private suspend fun Agent.putOutFire() {
    val level = body.level
    val feet = body.player.blockPosition()
    if (level.dimension() == Level.NETHER) return
    val isPoured = pourBucket(Items.WATER_BUCKET, feet.below(), Direction.UP) {
        level.getFluidState(feet).type == Fluid.WATER
    }
    if (isPoured) recoverWaterInPlace(feet)
}

private fun dryGround(level: BlockGetter, feet: BlockPos): BlockPos? =
    BlockPos.betweenClosed(feet.offset(-5, -1, -5), feet.offset(5, 3, 5)).map(BlockPos::immutable)
        .filter { pos ->
            level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
                listOf(pos, pos.above()).all {
                    level.getBlockState(it).getCollisionShape(level, it).isEmpty && level.getFluidState(it).isEmpty
                }
        }
        .minByOrNull { it.distSqr(feet) }
