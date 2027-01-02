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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.Level

/**
 * A hidden base in one dimension: where the bot lives, its chest and the block that closes it.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StashState @JvmOverloads constructor(
    public val home: BlockPos? = null,
    public val chest: BlockPos? = null,
    public val isSealed: Boolean = false,
    public val stashedItems: Int = 0,
    public val sealPos: BlockPos? = null,
    public val dimensionId: String = Level.OVERWORLD,
) {
    internal val isPlaced: Boolean get() = home != null || chest != null
}
