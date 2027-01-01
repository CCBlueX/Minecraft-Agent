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
package net.ccbluex.agent.navigation.run

/**
 * How a [net.ccbluex.agent.navigation.Navigator] works out and plays its runs, see
 * [net.ccbluex.agent.navigation.Options.speedrun].
 *
 * @agent claude-opus-5-6
 */
public class Speedrun private constructor(private val values: Values) {

    public constructor() : this(Values())

    /**
     * The most game ticks the player stands while its run is worked out.
     */
    public val thinkTicks: Int get() = values.thinkTicks

    /**
     * The ticks simulated to work out a run. The same budget and [seed] give the same run on any machine, unless
     * [thinkTicks] are over first.
     */
    public val budget: Long get() = values.budget
    public val seed: Long get() = values.seed

    /**
     * How many parts of a search run at the same time. All searches together take half the processor at most.
     */
    public val threads: Int get() = values.threads

    /**
     * How far the view turns in a tick, in degrees; null for what the body can, 90 on a client and 40 for a bot.
     */
    public val turnSpeed: Float? get() = values.turnSpeed

    /**
     * Whether the run goes over drops a fall down which hurts.
     */
    public val riskyJumps: Boolean get() = values.riskyJumps

    public fun withThinkTicks(thinkTicks: Int): Speedrun = Speedrun(values.copy(thinkTicks = thinkTicks))

    public fun withBudget(budget: Long): Speedrun = Speedrun(values.copy(budget = budget))

    public fun withSeed(seed: Long): Speedrun = Speedrun(values.copy(seed = seed))

    public fun withThreads(threads: Int): Speedrun = Speedrun(values.copy(threads = threads))

    public fun withTurnSpeed(turnSpeed: Float?): Speedrun = Speedrun(values.copy(turnSpeed = turnSpeed))

    public fun withRiskyJumps(riskyJumps: Boolean): Speedrun = Speedrun(values.copy(riskyJumps = riskyJumps))

    override fun equals(other: Any?): Boolean = other is Speedrun && other.values == values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = values.toString()

    private data class Values(
        val thinkTicks: Int = 360,
        val budget: Long = 150_000_000,
        val seed: Long = 0,
        val threads: Int = 3,
        val turnSpeed: Float? = null,
        val riskyJumps: Boolean = true,
    ) {
        init {
            require(thinkTicks > 0 && budget > 0 && threads > 0 && (turnSpeed == null || turnSpeed > 0f))
        }

        override fun toString(): String = "Speedrun(thinkTicks=$thinkTicks, budget=$budget, seed=$seed, " +
            "threads=$threads, turnSpeed=$turnSpeed, riskyJumps=$riskyJumps)"
    }
}
