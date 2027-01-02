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
import java.util.function.ToDoubleFunction

/**
 * One thing an option is judged by: its value times [weight]. The option with the highest sum is chosen.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Factor<T>(
    public val name: String,
    public val weight: Double,
    private val value: ToDoubleFunction<T>,
) {

    public fun withWeight(weight: Double): Factor<T> = Factor(name, weight, value)

    public fun of(option: T): Double = weight * value.applyAsDouble(option)
}

/** @agent claude-opus-5-6 */
internal fun <T> List<Factor<T>>.of(option: T): Double = sumOf { it.of(option) }

/** @agent claude-opus-5-6 */
internal fun <T> List<Factor<T>>.reason(best: T, options: List<T>): String =
    maxByOrNull { score -> score.of(best) - options.sumOf(score::of) / options.size }?.name.orEmpty()
