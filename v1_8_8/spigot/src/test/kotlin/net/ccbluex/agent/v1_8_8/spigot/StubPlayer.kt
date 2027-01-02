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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Player
import java.io.File
import java.lang.reflect.Proxy

private const val MOST_TICKS = 1_000
private const val TICK_MILLIS = 5L

/**
 * An agent whose player does nothing and carries nothing.
 *
 * @agent claude-opus-5-6
 */
internal fun stubAgent(name: String, level: Level = StubLevel()): Agent {
    val player = stub<Player> {
        when (it) {
            "getScoreboardName" -> name
            "blockPosition" -> BlockPos(10, 64, 10)
            "isAlive" -> true
            "level" -> level
            else -> null
        }
    }
    val body = StubBotBody(level, player)
    return Agent(body, Navigator(body), Skills())
}

/**
 * Ticks the game until it has read its file and begun to play. The level has no such player, which makes it a
 * spectator, so it then only waits.
 *
 * @agent claude-opus-5-6
 */
internal fun Smp.begin(agent: Agent): Smp {
    repeat(MOST_TICKS) {
        if (session != null) return this
        tick(agent)
        Thread.sleep(TICK_MILLIS)
    }
    error("It never began to play")
}

/**
 * Waits until every save asked for so far is on disk.
 *
 * @agent claude-opus-5-6
 */
internal fun flushSaves() {
    SnapshotFile(SmpSnapshot::class.java, File("unused")).flush()
}

/**
 * An interface whose methods return what [answer] has for their name, else nothing.
 *
 * @agent claude-opus-5-6
 */
internal inline fun <reified T> stub(crossinline answer: (String) -> Any?): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> answer(method.name) ?: defaultReturn(method.returnType) } as T

/**
 * @agent gemini-4-neon
 */
internal fun defaultReturn(type: Class<*>): Any? = when (type) {
    Boolean::class.javaPrimitiveType -> false
    Int::class.javaPrimitiveType -> 0
    Long::class.javaPrimitiveType -> 0L
    Float::class.javaPrimitiveType -> 0f
    Double::class.javaPrimitiveType -> 0.0
    else -> null
}
