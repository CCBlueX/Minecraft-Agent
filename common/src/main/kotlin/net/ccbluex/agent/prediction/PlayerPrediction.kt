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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity

/**
 * What a player with these [kinematics] does next: one of some [modes], each along its trajectory.
 *
 * @agent claude-opus-5-6
 */
internal class PlayerPrediction private constructor(
    val kinematics: Kinematics,
    private val modes: List<Mode>,
    private val trajectories: List<Trajectory>,
) {
    val isStanding: Boolean get() = kinematics.isStanding

    fun placesAfter(ticks: Double): List<Place> = modes.indices.map {
        val mode = modes[it]
        Place(mode.weight, trajectories[it].positionAt(ticks), mode.deviationAfter(ticks))
    }

    companion object {
        fun of(level: Level, player: Entity?, kinematics: Kinematics): PlayerPrediction {
            val modes = Mode.of(kinematics)
            if (kinematics.isStanding) {
                return PlayerPrediction(kinematics, modes, modes.map { Trajectory { kinematics.pos } })
            }
            val ground = Ground(level, player)
            return PlayerPrediction(kinematics, modes, modes.map { Rollout(ground, kinematics, it).run() })
        }
    }
}
