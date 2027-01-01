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

import net.ccbluex.agent.natives.NativeFighter

/**
 * What a host changed of [Tactics.DEFAULT]. The library has the built-in scores itself and only takes their weights; it
 * asks for the host's own by their place in [moves], [targets] and [blasts].
 *
 * @agent claude-opus-5-6
 */
internal class HostScores(private val tactics: Tactics) {
    val moves = own(tactics.moves, Moves.DEFAULT)
    val targets = own(tactics.targets, Opponents.DEFAULT)
    val blasts = own(tactics.blasts, Blasts.DEFAULT)

    private fun <T> own(scores: List<Score<T>>, builtIn: List<Score<T>>): List<Score<T>> =
        scores.filter { score -> builtIn.none(score::isSameAs) }

    fun weigh(fighter: NativeFighter) {
        weigh(fighter, MOVES, tactics.moves, Moves.DEFAULT)
        weigh(fighter, TARGETS, tactics.targets, Opponents.DEFAULT)
        weigh(fighter, BLASTS, tactics.blasts, Blasts.DEFAULT)
    }

    private fun <T> weigh(fighter: NativeFighter, kind: Int, scores: List<Score<T>>, builtIn: List<Score<T>>) {
        for (score in builtIn) {
            val weight = scores.filter(score::isSameAs).sumOf { it.weight }
            if (weight != score.weight) fighter.weighScore(kind, score.name, weight / score.weight)
        }
        own(scores, builtIn).forEachIndexed { index, score -> fighter.addScore(kind, score.name, index) }
    }

    companion object {
        const val MOVES = 0
        const val TARGETS = 1
        const val BLASTS = 2
    }
}
