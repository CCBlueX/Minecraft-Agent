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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.gametest.harness.GameTestScope
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.ai.attributes.Attributes
import java.util.function.Consumer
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

/**
 * Notes the routes and every tick of a parkour run, and logs them when it fails.
 *
 * @agent claude-opus-5-6
 */
internal object ParkourTrace : Listener {

    private const val SLOW_TICKS = 300

    private val lines = ArrayList<String>()
    private val ticks = Consumer<LocalPlayer> { player ->
        val keys = player.input.keyPresses
        val pressed = listOf(
            "W" to keys.forward(), "S" to keys.backward(), "A" to keys.left(), "D" to keys.right(),
            "jump" to keys.jump(), "sneak" to keys.shift(), "sprint" to keys.sprint(),
        ).filter { it.second }.joinToString("+") { it.first }
        val (pos, delta) = player.position() to player.deltaMovement
        lines += "${player.tickCount} at ${pos.x} ${pos.y} ${pos.z} moving ${delta.x} ${delta.y} ${delta.z} " +
            "yaw ${player.yRot} speed ${player.getAttributeValue(Attributes.MOVEMENT_SPEED)} " +
            "ground ${player.onGround()} sprints ${player.isSprinting} keys $pressed"
    }

    override fun routeFound(path: Route) {
        lines += "route " + path.steps.joinToString("; ") { step ->
            val jump = step.jump ?: return@joinToString step.to.toShortString()
            "${step.to.toShortString()} from ${jump.runUp} takeoff ${jump.takeoff} jumps ${jump.jumps} " +
                "hops ${jump.hops} margin ${jump.margin} aim ${jump.aim}"
        }
    }

    override fun stepReached(index: Int, pos: BlockPos) {
        lines += "reached $index"
    }

    override fun stuck(pos: BlockPos) {
        lines += "stuck at $pos"
    }

    /**
     * Why [run] failed, or null; logs a run that took far too long as well.
     */
    fun record(run: () -> String?): String? {
        lines.clear()
        GameTicks.afterPlayerTick.addIfAbsent(ticks)
        try {
            val failure = run()
            if (failure != null || lines.size > SLOW_TICKS) {
                logger.info("TRACE {}\n{}", failure ?: "slow", lines.joinToString("\n"))
            }
            return failure
        } finally {
            GameTicks.afterPlayerTick.remove(ticks)
        }
    }
}
