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
package net.ccbluex.agent.v26_4_1.paper.benchmark

import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.BotSettings
import net.ccbluex.agent.bukkit.Bots
import net.ccbluex.agent.navigation.Options
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.WorldCreator
import org.bukkit.generator.ChunkGenerator

/**
 * The walks of a benchmark: bots start in a natural world, then go to and fro on courses of their own.
 *
 * @agent claude-opus-5-6
 */
internal class Walks(private val benchmark: Benchmark, private val bots: Bots) {

    /**
     * Where a bot goes to and fro, on the course [index].
     */
    private enum class Course(val from: Place, val to: Place) {
        STANDING(Place(0, 0, -12), Place(0, 0, -12)),
        WALKING(Place(0, 0, -10), Place(0, 0, -38)),
        PARKOUR(Place(0, 2, 0), Place(0, 3, 24)),
    }

    private data class Place(val x: Int, val y: Int, val z: Int) {
        fun on(world: World, index: Int): Location =
            Location(world, index * WIDTH + x + 0.5, FLOOR + y.toDouble(), z + 0.5)
    }

    private val world: World by lazy {
        val void = object : ChunkGenerator() {}
        checkNotNull(WorldCreator("benchmark").generator(void).createWorld()).also(::build)
    }

    suspend fun run(only: List<String>?) {
        if (only == null || "start" in only) startInNature()
        warmUp()
        for (count in listOf(1, 20, 100)) {
            for (course in Course.entries) {
                val title = "${course.name.lowercase()}-$count"
                if (only != null && title !in only) continue
                walk(course, count, settle = 60) { each -> benchmark.measure(title, 200, each) }
            }
        }
    }

    private suspend fun startInNature() {
        val nature = benchmark.server.worlds.first()
        nature.setGameRule(GameRules.SPAWN_MOBS, false)
        for (x in -6..6) {
            for (z in -6..6) nature.addPluginChunkTicket(x, z, benchmark)
        }
        fun top(x: Int, z: Int) = nature.getHighestBlockAt(x, z).location.add(0.5, 1.0, 0.5)
        val starts = List(20) { top(it % 5 * 24 - 48, it / 5 * 24 - 36) }
        benchmark.waitTicks(40)
        lateinit var all: List<Bot>
        var tick = 0
        benchmark.measure("start-20", 200) {
            if (tick == 0) all = starts.mapIndexed { index, start -> spawn("Nature$index", start, Options()) }
            if (tick == 1) all.forEachIndexed { index, bot -> bot.moveTo(starts[(index + 7) % starts.size], 1.0) }
            tick++
        }
        all.forEach(bots::remove)
    }

    private suspend fun warmUp() {
        val ticking = benchmark.server.serverTickManager
        ticking.tickRate = 60f
        for (course in listOf(Course.WALKING, Course.PARKOUR)) {
            walk(course, count = 20, settle = 0) { each ->
                repeat(600) {
                    each()
                    benchmark.waitTicks(1)
                }
            }
        }
        ticking.tickRate = 20f
    }

    private suspend fun walk(course: Course, count: Int, settle: Int, measured: suspend (each: () -> Unit) -> Unit) {
        val options = Options(canParkour = true, riskyJumps = course == Course.PARKOUR)
        val goals = MutableList(count) { course.to }
        val all = List(count) { spawn("$course$it", course.from.on(world, it), options) }
        fun turnBack() = all.forEachIndexed { index, bot ->
            val player = bot.player ?: return@forEachIndexed
            val at = player.location
            if (at.y < FLOOR - 3) player.teleport(course.from.on(world, index))
            if (course.from == course.to || at.distance(goals[index].on(world, index)) > 1.2) return@forEachIndexed
            goals[index] = if (goals[index] == course.to) course.from else course.to
            bot.moveTo(goals[index].on(world, index), 0.5)
        }
        all.forEachIndexed { index, bot -> bot.moveTo(course.to.on(world, index), 0.5) }
        repeat(settle) {
            turnBack()
            benchmark.waitTicks(1)
        }
        measured(::turnBack)
        all.forEach(bots::remove)
        benchmark.waitTicks(5)
    }

    private fun spawn(name: String, at: Location, options: Options): Bot =
        bots.spawn(at, name, settings = BotSettings(navigation = options, respawns = false)).also {
            it.player?.isInvulnerable = true
        }

    private fun build(world: World) {
        for (x in -1..(100 * WIDTH shr 4)) {
            for (z in -3..2) world.addPluginChunkTicket(x, z, benchmark)
        }
        world.fill(-8..100 * WIDTH + 8, FLOOR - 4..<FLOOR, -40..-8)
        for (index in 0..<100) {
            val x = index * WIDTH
            world.fill(x - 3..x + 1, FLOOR..FLOOR + 1, -18..-18)
            world.fill(x - 1..x + 3, FLOOR..FLOOR + 1, -28..-28)
            world.fill(x - 2..x + 2, FLOOR + 1..FLOOR + 1, -3..2)
            world.fill(x..x, FLOOR + 1..FLOOR + 1, 5..6)
            world.fill(x + 1..x + 1, FLOOR + 2..FLOOR + 2, 9..10)
            world.fill(x..x, FLOOR + 1..FLOOR + 1, 13..14)
            world.fill(x..x, FLOOR + 1..FLOOR + 1, 18..19)
            world.fill(x - 2..x + 2, FLOOR + 2..FLOOR + 2, 22..26)
        }
    }

    private fun World.fill(xs: IntRange, ys: IntRange, zs: IntRange) {
        for (x in xs) {
            for (z in zs) {
                for (y in ys) getBlockAt(x, y, z).setType(Material.STONE, false)
            }
        }
    }

    private companion object {
        const val FLOOR = 64
        const val WIDTH = 6
    }
}
