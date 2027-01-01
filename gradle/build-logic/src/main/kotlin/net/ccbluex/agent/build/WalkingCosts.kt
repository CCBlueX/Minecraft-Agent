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
package net.ccbluex.agent.build

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.util.Locale

/**
 * Prints the costs of bot ticks as a table: a walk in each line, Kotlin's numbers beside the library's.
 *
 * @agent claude-opus-5-6
 */
@DisableCachingByDefault(because = "prints")
abstract class WalkingCosts : DefaultTask() {

    @get:Internal
    abstract val costs: DirectoryProperty

    @get:Input
    abstract val rounds: Property<Int>

    /**
     * @agent claude-opus-5-6
     */
    private class Ticks(private val bots: Int, private val nanos: List<Long>, private val bytes: List<Long>) {
        private val sorted = nanos.sorted()
        val columns = listOf(
            "%.1f".format(Locale.ROOT, nanos.average() / 1000 / bots),
            "%.2f".format(Locale.ROOT, sorted[sorted.size * 99 / 100] / 1.0E6),
            "%.2f".format(Locale.ROOT, sorted.last() / 1.0E6),
            "%.0f".format(Locale.ROOT, bytes.average() / bots),
        )
    }

    @TaskAction
    fun print() {
        val modes = listOf("kotlin", "native").map(::read)
        println("| walk-bots | us a bot and tick | p99 ms a tick | worst ms a tick | bytes a bot and tick |")
        println("|---|---|---|---|---|")
        for (title in modes.first().keys) {
            val (kotlin, native) = modes.map { it[title]?.columns ?: return@map List(4) { "-" } }
            println(kotlin.zip(native) { one, other -> "$one -> $other" }.joinToString(" | ", "| $title | ", " |"))
        }
    }

    private fun read(mode: String): Map<String, Ticks> = (1..rounds.get())
        .flatMap { costs.get().file("$mode-$it.txt").asFile.readLines() }
        .map { it.split(' ') }
        .groupBy { it[0] }
        .mapValues { (title, ticks) ->
            Ticks(title.substringAfterLast('-').toInt(), ticks.map { it[1].toLong() }, ticks.map { it[2].toLong() })
        }
}
