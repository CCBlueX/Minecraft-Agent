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

/**
 * Combat potion buff brewed autonomously by [SmpBrewing].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class BrewTarget {
    FIRE_RESISTANCE,
    STRENGTH,
    SPEED,
}

/**
 * Controls autonomous potion-brewing stand operation for SMP combat sustainment.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BrewOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val minPerTarget: Int = 1,
    public val preferSplash: Boolean = true,
    public val preferExtended: Boolean = true,
    public val preferStrong: Boolean = true,
    public val targets: List<BrewTarget> = listOf(BrewTarget.FIRE_RESISTANCE, BrewTarget.STRENGTH, BrewTarget.SPEED),
    public val range: Double = 16.0,
) {
    public companion object {
        @JvmField
        public val DISABLED: BrewOptions = BrewOptions(enabled = false)
    }
}

/**
 * Result of executing one autonomous brewing-stand batch.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BrewResult @JvmOverloads constructor(
    public val target: BrewTarget? = null,
    public val potionsBrewed: Int = 0,
    public val fuelLoaded: Int = 0,
    public val stagesCompleted: Int = 0,
    public val bottlesFilled: Int = 0,
    public val wartHarvested: Int = 0,
) {
    /**
     * Whether at least one combat potion was extracted from the brewing stand.
     */
    public val didBrew: Boolean
        get() = potionsBrewed > 0
}
