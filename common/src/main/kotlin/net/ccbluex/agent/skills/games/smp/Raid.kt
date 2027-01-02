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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Player

/**
 * @agent gemini-4-neon
 */
internal enum class Raid {
    RAIDER_NEAR_BASE,
    SEAL_BROKEN,
    CHEST_TAMPERED,
}

/**
 * @agent claude-opus-5-6
 */
internal fun Session.strangersNear(pos: BlockPos, range: Double): List<Player> = agent.body.players().filter {
    it !== agent.body.player && it.isAlive && !it.isSpectator && !senses.isTeammate(it) &&
        pos.closerToCenterThan(it.position(), range)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.raidOn(stash: StashState): Raid? {
    val level = agent.body.level
    val home = bases.home ?: return null
    val seal = stash.sealPos ?: home.above(2)
    val chest = stash.chest
    return when {
        strangersNear(home, options.stash.raidDetectRadius).isNotEmpty() -> Raid.RAIDER_NEAR_BASE
        !home.closerToCenterThan(agent.body.player.position(), 48.0) -> null
        stash.isSealed && level.isLoaded(seal) && level.getBlockState(seal).canBeReplaced() -> Raid.SEAL_BROKEN
        chest != null && level.isLoaded(chest) && !level.getBlockState(chest).`is`(Blocks.CHEST) -> Raid.CHEST_TAMPERED
        else -> null
    }
}
