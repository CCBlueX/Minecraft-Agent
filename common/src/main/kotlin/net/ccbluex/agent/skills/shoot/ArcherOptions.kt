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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.prediction.Teams

/**
 * How an [Archer] aims and when it shoots. Each `with` function returns a copy.
 *
 * @agent claude-opus-5-6
 */
public class ArcherOptions private constructor(
    public val teams: Teams,
    public val aimHeight: Double?,
    public val requiredHitChance: RequiredHitChance,
) {
    /**
     * Who is on the same side, so that standing next to each other is no fight.
     */
    public fun withTeams(teams: Teams): ArcherOptions = ArcherOptions(teams, aimHeight, requiredHitChance)

    /**
     * Aims at this height of the body, from 0 at the feet to 1 at the top of the head; null for where an arrow hits
     * most likely.
     */
    public fun withAimHeight(aimHeight: Double?): ArcherOptions = ArcherOptions(teams, aimHeight, requiredHitChance)

    public fun withRequiredHitChance(requiredHitChance: RequiredHitChance): ArcherOptions =
        ArcherOptions(teams, aimHeight, requiredHitChance)

    public companion object {
        @JvmField
        public val DEFAULT: ArcherOptions = ArcherOptions(Teams.BY_ARMOR_COLOR, null, RequiredHitChance.BY_DISTANCE)
    }
}

/**
 * How likely an arrow has to hit to be let go, from 0 to 1.
 *
 * @agent claude-opus-5-6
 */
public fun interface RequiredHitChance {

    /**
     * For a player [distance] blocks away, with the bow drawn [overdrawnTicks] longer than wanted.
     */
    public fun at(distance: Double, overdrawnTicks: Int): Double

    public companion object {
        /**
         * Higher far away, and lower the longer the bow is drawn.
         *
         * From LiquidBounce: [AutoBowMotionBayes.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionBayes.kt#L212-L231)
         */
        @JvmField
        public val BY_DISTANCE: RequiredHitChance = RequiredHitChance { distance, overdrawnTicks ->
            val (wanted, lowest) = when {
                distance >= 45.0 -> 0.72 to 0.62
                distance >= 38.0 -> 0.56 to 0.44
                distance >= 25.0 -> 0.46 to 0.30
                distance >= 16.0 -> 0.38 to 0.30
                distance >= 8.0 -> 0.42 to 0.30
                else -> 0.0 to 0.0
            }
            if (overdrawnTicks < 10) maxOf(lowest, wanted - 0.020 * overdrawnTicks) else lowest
        }
    }
}
