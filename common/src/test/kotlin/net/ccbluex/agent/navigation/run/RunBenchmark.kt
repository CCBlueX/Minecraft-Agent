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

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.follow
import net.ccbluex.agent.navigation.tickInput
import net.ccbluex.agent.navigation.walk.TestCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.terrain.MotionGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Level
import java.io.File
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Has a [Navigator] run each course of a folder and prints how many ticks it took, next to the human record and to the
 * last time: `./gradlew :common:benchmarkRuns -Pcourses=<folder> [-Pbudget=<ticks>] [-Pseed=<n>] [-Pevery=<n>]
 * [-PmaxFall=<blocks>]`.
 *
 * @agent claude-opus-5-6
 */
internal object RunBenchmark {

    private const val SUFFIX = ".txt.gz"
    private const val COURSES_AT_ONCE = 2
    private const val RANGE = 1000

    @JvmStatic
    fun main(args: Array<String>) {
        MinecraftBootstrap.ensureInitialized()
        val (folder, results) = args
        val (budget, seed, every, maxFall) = args.drop(2).map(String::toLong)
        val speedrun = Speedrun().withThinkTicks(Int.MAX_VALUE).withBudget(budget).withSeed(seed)
        val options = Options(maxFall = maxFall.toInt(), pathRange = RANGE, speedrun = speedrun)
        val files = checkNotNull(File(folder).listFiles { file -> file.name.endsWith(SUFFIX) }).sorted()
            .filterIndexed { index, _ -> index % every == 0L }
        val last = read(File(results))

        val pool = Executors.newFixedThreadPool(COURSES_AT_ONCE)
        val tries = files.map { file ->
            pool.submit(Callable { run(file, options).also { println(it.line(last[it.name])) } })
        }.map { it.get() }
        pool.shutdown()
        File(results).writeText(tries.joinToString("\n") { "${it.name}\t${it.ticks ?: ""}\t${it.record}" })
        println(summary(tries, last))
    }

    private fun read(results: File): Map<String, Int?> = if (!results.exists()) {
        emptyMap()
    } else {
        results.readLines().map { it.split('\t') }.associate { (name, ticks) -> name to ticks.toIntOrNull() }
    }

    private fun run(file: File, options: Options): Try {
        val course = file.inputStream().use(TestCourse::read)
        return Try(file.name.removeSuffix(SUFFIX), Attempt(course, options).ticks(), course.record)
    }

    private fun summary(tries: List<Try>, last: Map<String, Int?>): String {
        val solved = tries.filter { it.ticks != null }
        val both = solved.filter { last[it.name] != null }
        val now = "Solved ${solved.size} of ${tries.size}, " +
            "${solved.count { it.ticks!! < it.record }} below the record\nTicks ${share(solved.sumOf { it.ticks!! }, solved.sumOf { it.record })} of the record"
        return if (both.isEmpty()) {
            now
        } else {
            now + "\nLast time solved ${tries.count { last[it.name] != null }}, " +
                "on the ${both.size} solved both times ticks " +
                share(both.sumOf { it.ticks!! }, both.sumOf { last[it.name]!! })
        }
    }

    private fun share(ticks: Int, other: Int): String =
        "$ticks / $other = %.2f %%".format(Locale.ROOT, ticks * 100.0 / other)

    /**
     * How many [ticks] the course [name] with the human [record] took, null where the player never got there.
     */
    private class Try(val name: String, val ticks: Int?, val record: Int) {
        fun line(last: Int?): String = "$name: ${ticks ?: "unsolved"}, record $record, last ${last ?: "unsolved"}"
    }
}

/**
 * A player at the start of [course] moved by the keys of a [Navigator] with [options].
 *
 * @agent claude-opus-5-6
 */
private class Attempt(private val course: TestCourse, options: Options) {

    private val player = TestLevel(course.world).player(course.start, 0f)
    private val motion = PlayerMotion(MotionGrid(course.world.terrain())).also {
        it.reset(course.start, PlayerMotion.RESTING, onGround = true)
    }
    private var view = player.yRot
    private val keys = TestBody(player)
    private val navigator = Navigator(object : Body by keys {
        override val level: Level = object : Level by keys.level {
            override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = course.world
        }
        override val traits = BodyTraits(exactSimulation = false, navigatesInMovementTick = true)

        override fun look(rotation: ViewRotation, purpose: LookPurpose) {
            view = rotation.yRot
        }
    }, options)

    private val destination = BoxDestination(course.finish)

    private val hasFinished: Boolean
        get() = course.finish.intersects(player.boundingBox.toAgent())

    /**
     * The ticks from the first step to where the player touches the finish, null where it runs to none.
     */
    fun ticks(): Int? {
        while (motion.position == course.start) {
            tick()
            Thread.sleep(1)
        }
        return (1..course.record * 2).firstOrNull { _ -> hasFinished.also { if (!it) tick() } }
    }

    private fun tick() {
        navigator.navigate(destination)
        val pressedYRot = player.yRot
        player.yRot = view
        motion.tickInput(view, keys.pressed.turned(pressedYRot, view))
        player.follow(motion)
    }
}
