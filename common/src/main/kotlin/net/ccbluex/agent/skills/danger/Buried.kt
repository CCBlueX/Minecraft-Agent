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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.world.entity.Player

/**
 * Whether [player]'s head is in a full block, as under gravel that fell on it, where it suffocates.
 *
 * @agent claude-opus-5-6
 */
internal fun isBuried(player: Player): Boolean {
    val eyes = BlockPos.containing(player.eyePosition)
    return player.level().getBlockState(eyes).isCollisionShapeFullBlock(player.level(), eyes)
}

/**
 * Digs its head free, and again while more falls in; whether it can breathe.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.digHeadFree(): Boolean {
    val player = body.player
    listener.step("digging its head free")
    repeat(FALLING_BLOCKS) {
        if (!isBuried(player)) return true
        if (!dig(BlockPos.containing(player.eyePosition), forDrops = false)) return false
    }
    return !isBuried(player)
}

private const val FALLING_BLOCKS = 16
