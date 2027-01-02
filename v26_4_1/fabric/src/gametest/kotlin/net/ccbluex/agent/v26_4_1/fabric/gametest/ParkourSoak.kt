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

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.gametest.harness.GameTestScope
import kotlin.concurrent.thread

/**
 * Runs every parkour course [runs] times and logs the falls of each. With [loadThreads], that many threads keep the
 * processor busy and the client stutters, as on a slow computer.
 *
 * @agent claude-opus-5-6
 */
internal class ParkourSoak(
    private val courses: List<String>,
    private val runs: Int,
    private val loadThreads: Int,
) {

    @Volatile
    private var isLoaded = false
    private val stutter = Runnable { if (Math.random() < STUTTER_SHARE) Thread.sleep(STUTTER_MILLIS) }

    fun start(scope: GameTestScope) {
        check(runs == 1 || courses !in failed) { "The harness repeats a failed test, which a soak is not for" }
        if (loadThreads == 0) return
        isLoaded = true
        repeat(loadThreads) {
            thread(isDaemon = true, name = "load $it") { while (isLoaded) Thread.onSpinWait() }
        }
        scope.context.onClient { GameTicks.clientTick.addIfAbsent(stutter) }
    }

    fun stop(scope: GameTestScope) {
        isLoaded = false
        scope.context.onClient { GameTicks.clientTick.remove(stutter) }
    }

    /**
     * The failures of [run], repeated for the course [name], with a pause between: two teleports from one place soon
     * after each other look like setbacks, which the walk then keeps away from.
     */
    fun runs(scope: GameTestScope, name: String, run: () -> String?): List<String> {
        val failures = (1..runs).mapNotNull { number ->
            if (number > 1) scope.ticks(PAUSE_TICKS)
            ParkourTrace.record(run)?.let { "$name: $it" + if (runs > 1) " in run $number" else "" }
        }
        if (runs > 1) logger.info("SOAK {}: {} of {} runs failed", name, failures.size, runs)
        if (failures.isNotEmpty()) failed += courses
        return failures
    }

    companion object {
        private const val PAUSE_TICKS = 15
        private const val STUTTER_SHARE = 0.1
        private const val STUTTER_MILLIS = 120L
        private val failed = HashSet<List<String>>()

        fun fromProperties(courses: List<String>) = ParkourSoak(
            courses,
            runs = Integer.getInteger("gametest.parkour.runs", 1),
            loadThreads = Integer.getInteger("gametest.parkour.load", 0),
        )
    }
}
