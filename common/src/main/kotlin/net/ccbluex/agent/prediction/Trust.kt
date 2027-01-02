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

import net.ccbluex.agent.math.Vec3
import java.util.UUID
import kotlin.math.exp

/**
 * From LiquidBounce: [AutoBowImmTracker.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowImmTracker.kt#L28-L122), [AutoBowAiSkillTracker.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiSkillTracker.kt#L31-L122)
 */
internal class Trust(
    private val prior: DoubleArray,
    private val checks: List<Check>,

    private val benefitOfDoubt: Double,
    private val limits: ClosedFloatingPointRange<Double> = 0.0..1.0,
) {
    class Check(val ticks: Int, val deviation: Double, val memory: Double)

    private class Guesses(val tick: Int, val positions: List<Array<Vec3>>)

    private val guesses = HashMap<UUID, ArrayDeque<Guesses>>()
    private val shares = HashMap<UUID, DoubleArray>()

    operator fun get(id: UUID): DoubleArray? = shares[id]

    fun record(id: UUID, tick: Int, positionsIn: (ticks: Int) -> Array<Vec3>) {
        val recorded = guesses.getOrPut(id) { ArrayDeque() }
        if (recorded.lastOrNull()?.tick == tick) {
            return
        }
        recorded.addLast(Guesses(tick, checks.map { positionsIn(it.ticks) }))
        if (recorded.size > MAX_GUESSES) {
            recorded.removeFirst()
        }
    }

    fun update(trails: Trails, tick: Int) {
        guesses.keys.removeIf { trails[it] == null }
        shares.keys.removeIf { trails[it] == null }
        for ((id, recorded) in guesses) {
            val trail = trails[id]?.takeIf { it.isFresh } ?: continue
            for (guess in recorded) {
                val due = checks.indexOfFirst { tick - guess.tick == it.ticks }
                if (due >= 0) {
                    shares[id] = weigh(shares[id] ?: prior, guess.positions[due], trail.last.pos, checks[due])
                }
            }
        }
    }

    fun clear() {
        guesses.clear()
        shares.clear()
    }

    private fun weigh(before: DoubleArray, positions: Array<Vec3>, actual: Vec3, check: Check): DoubleArray {
        val fits = DoubleArray(positions.size) {
            val dx = positions[it].x - actual.x
            val dz = positions[it].z - actual.z
            -(dx * dx + dz * dz) * 0.5 / (check.deviation * check.deviation)
        }
        val best = fits.max()
        val after = DoubleArray(positions.size) {
            val expected = check.memory * before[it] + (1.0 - check.memory) * prior[it]
            expected * (benefitOfDoubt + (1.0 - benefitOfDoubt) * exp(fits[it] - best))
        }
        val sum = after.sum()
        return DoubleArray(after.size) { (after[it] / sum).coerceIn(limits) }
    }

    private companion object {
        const val MAX_GUESSES = 10
    }
}
