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

import com.sun.management.ThreadMXBean
import net.ccbluex.agent.bukkit.MinecraftAgent
import org.bukkit.plugin.java.JavaPlugin
import java.lang.management.ManagementFactory
import java.nio.file.Path
import java.util.logging.Level
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine
import kotlin.io.path.writeLines

/**
 * Walks bots on a server, writes what each tick of them cost to the file `benchmark.to` and stops the server.
 *
 * @agent claude-opus-5-6
 */
class Benchmark : JavaPlugin() {

    private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private var startNanos = 0L
    private var startBytes = 0L
    private val costs = ArrayList<String>()

    /**
     * What the ticks are counted for; null while nothing is measured.
     */
    private var title: String? = null

    override fun onEnable() {
        server.scheduler.runTaskTimer(this, Runnable {
            startBytes = threads.currentThreadAllocatedBytes
            startNanos = System.nanoTime()
        }, 1, 1)
        MinecraftAgent.start(this)
        server.scheduler.runTaskTimer(this, Runnable {
            val nanos = System.nanoTime() - startNanos
            val bytes = threads.currentThreadAllocatedBytes - startBytes
            title?.let { costs += "$it $nanos $bytes" }
        }, 1, 1)
        server.scheduler.runTaskLater(this, Runnable { start() }, 20)
    }

    override fun onDisable() = MinecraftAgent.stop()

    private fun start() {
        suspend {
            val only = System.getProperty("benchmark.only")?.split(',')
            Walks(this, MinecraftAgent.bots()).run(only)
        }.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
            result.onFailure { logger.log(Level.SEVERE, "The benchmark failed", it) }
            result.onSuccess { Path.of(System.getProperty("benchmark.to")).writeLines(costs) }
            server.shutdown()
        })
    }

    suspend fun waitTicks(ticks: Int) = suspendCoroutine { waiting ->
        server.scheduler.runTaskLater(this, Runnable { waiting.resume(Unit) }, ticks.toLong())
    }

    suspend fun measure(title: String, ticks: Int, each: () -> Unit) {
        this.title = title
        repeat(ticks) {
            each()
            waitTicks(1)
        }
        this.title = null
    }
}
