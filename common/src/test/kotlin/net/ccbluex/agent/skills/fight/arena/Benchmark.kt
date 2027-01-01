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

package net.ccbluex.agent.skills.fight.arena

import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.v26_4_1.toAgent
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.io.path.Path

/** @agent claude-opus-5-6 */
fun main(args: Array<String>) {
    val out = System.out
    TestInventories.bootstrap()
    val seeds = args.firstOrNull()?.toLong() ?: 200L
    val names = args.drop(1)
    val scenarios = Scenario.ALL.filter { names.isEmpty() || it.name in names }
    val isNative = NativeLibrary.load(Path(""))
    val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
    val started = System.nanoTime()
    val played = scenarios.map { scenario ->
        (1L..seeds).map { seed -> pool.submit<Bout> { arena(scenario, seed, isNative).fight() } }
    }
    out.println("| scenario | wins | draws | void deaths | their void deaths | health | their health | ticks |")
    out.println("|---|---:|---:|---:|---:|---:|---:|---:|")
    val all = try {
        scenarios.zip(played).flatMap { (scenario, bouts) ->
            bouts.map(Future<Bout>::get).also { out.println(row(scenario.name, it)) }
        }
    } finally {
        pool.shutdownNow()
    }
    out.println(row("all", all))
    val seconds = (System.nanoTime() - started) / 1_000_000_000
    out.println("\n$seeds bouts per scenario in $seconds s, checksum ${all.hashCode()}")
    out.println(if (isNative) "Fought by the native library" else "Fought by Kotlin")
}

/**
 * A fight is native once the library knows the blocks, in a game since the first search.
 *
 * @agent claude-opus-5-6
 */
private fun arena(scenario: Scenario, seed: Long, isNative: Boolean): Arena {
    val arena = Arena(scenario, seed)
    if (isNative) arena.level.toAgent().copyAtOnce()
    return arena
}

private fun row(name: String, bouts: List<Bout>): String {
    fun share(count: Int) = 100.0 * count / bouts.size
    return "| %s | %.1f%% | %.1f%% | %.1f%% | %.1f%% | %.1f | %.1f | %.0f |".format(
        Locale.ROOT, name, share(bouts.count(Bout::won)), share(bouts.count(Bout::drawn)),
        share(bouts.sumOf(Bout::ourVoidDeaths)), share(bouts.sumOf(Bout::theirVoidDeaths)),
        bouts.map(Bout::ourHealth).average(), bouts.map(Bout::theirHealth).average(),
        bouts.map(Bout::ticks).average(),
    )
}
