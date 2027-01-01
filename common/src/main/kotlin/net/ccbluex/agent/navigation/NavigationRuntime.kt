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
package net.ccbluex.agent.navigation

import java.util.Random
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import java.util.function.LongSupplier

/**
 * What a [Navigator] takes from outside the game: the threads its searches run on, its luck and its clock.
 *
 * @agent claude-opus-5-6
 */
public class NavigationRuntime @JvmOverloads constructor(
    public val searchExecutor: Executor = ForkJoinPool.commonPool(),
    public val random: Random = Random(),
    public val nanoTime: LongSupplier = LongSupplier(System::nanoTime),
) {

    public companion object {

        /**
         * Searches within the tick and reads the time off [ticks], so the same [random] walks the same way however
         * fast or busy the machine is. For tests and for servers that run ahead of the clock.
         */
        @JvmStatic
        public fun ticked(random: Random, ticks: LongSupplier): NavigationRuntime =
            NavigationRuntime(Runnable::run, random) { ticks.asLong * TICK_NANOS }

        private val TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(50)
    }
}
