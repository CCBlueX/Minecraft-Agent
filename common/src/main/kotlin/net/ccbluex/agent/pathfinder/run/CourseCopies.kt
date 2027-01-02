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
package net.ccbluex.agent.pathfinder.run

import java.util.concurrent.ForkJoinTask
import java.util.concurrent.atomic.AtomicInteger

/**
 * As many copies of [course] as there are [threads] to simulate on it at the same time.
 *
 * @agent claude-opus-5-6
 */
internal class CourseCopies(val course: Course, threads: Int) {

    private val courses = List(threads) { course.copy() }

    /**
     * Calls [action] with each of [items] and the copy of the thread that does it, and waits for all.
     */
    fun <T> forEach(items: List<T>, action: (T, Course) -> Unit) {
        val next = AtomicInteger()
        ForkJoinTask.invokeAll(
            courses.take(items.size).map { course ->
                ForkJoinTask.adapt {
                    generateSequence { items.getOrNull(next.getAndIncrement()) }.forEach { action(it, course) }
                }
            },
        )
    }
}
