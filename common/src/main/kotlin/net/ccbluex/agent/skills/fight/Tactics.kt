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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.ExperimentalAgentApi

/**
 * What the built-in fighter scores its moves, targets and blasts by.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Tactics private constructor(
    public val moves: List<Factor<Maneuver>>,
    public val targets: List<Factor<Opponent>>,
    public val blasts: List<Factor<Blast>>,
) {

    public fun withMoves(moves: List<Factor<Maneuver>>): Tactics = Tactics(moves.toList(), targets, blasts)

    public fun withTargets(targets: List<Factor<Opponent>>): Tactics = Tactics(moves, targets.toList(), blasts)

    public fun withBlasts(blasts: List<Factor<Blast>>): Tactics = Tactics(moves, targets, blasts.toList())

    public companion object {

        @JvmField
        public val DEFAULT: Tactics = Tactics(Maneuvers.DEFAULT, Opponents.DEFAULT, Blasts.DEFAULT)
    }
}
