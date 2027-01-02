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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.build.use
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.skills.stations.Station
import net.ccbluex.agent.tick.waitTicks
import java.util.EnumSet
import java.util.function.Predicate

/**
 * Something a bot does on its own when it [canUse] it. One task serves every bot of a host, so it keeps no state of a
 * single one. Fights and dangers interrupt it.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public abstract class Task @JvmOverloads constructor(
    public val name: String,
    public val retryTicks: Int = 20,
    public val roles: Set<Role> = EnumSet.allOf(Role::class.java),
) {
    public abstract fun canUse(session: Session): Boolean

    /**
     * Does it and returns how much got done; after 0 the bot leaves it alone for [retryTicks].
     */
    public abstract suspend fun run(session: Session): Int

    /**
     * Hears everything the server says, whatever the bot is doing.
     */
    public open fun onEvent(session: Session, event: ServerEvent) {}

    override fun toString(): String = name

    public companion object {
        /**
         * A task for callers without coroutines: [tick] runs every tick until it returns true.
         */
        @JvmStatic
        public fun ticking(name: String, canUse: Predicate<Session>, tick: Predicate<Session>): Task =
            task(name, canUse = { canUse.test(this) }) {
                while (!tick.test(this)) waitTicks(1)
                1
            }
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun task(
    name: String,
    retryTicks: Int = 20,
    roles: Set<Role> = EnumSet.allOf(Role::class.java),
    canUse: Session.() -> Boolean,
    run: suspend Session.() -> Int,
): Task = object : Task(name, retryTicks, roles) {
    override fun canUse(session: Session) = session.canUse()

    override suspend fun run(session: Session) = session.run()
}

/**
 * Uses [station] near the bot's base whenever there is something to do at it. Only watchers wait at stasis chambers.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class StationTask @JvmOverloads constructor(
    public val station: Station,
    roles: Set<Role> = if (station is Stasis) EnumSet.of(Role.WATCHER) else EnumSet.allOf(Role::class.java),
) : Task(station.name, retryTicks = 60, roles) {
    override fun canUse(session: Session): Boolean = station.canUse(session.agent, session.center)

    override suspend fun run(session: Session): Int = station.use(session.agent, session.center, session.abort)

    override fun onEvent(session: Session, event: ServerEvent) {
        if (station is Stasis && event is ServerEvent.CallForHelp) station.call(event.sender)
    }
}
