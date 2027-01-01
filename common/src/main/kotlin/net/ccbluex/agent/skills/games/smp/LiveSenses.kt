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

import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class LiveSenses(private val session: Session, private val host: Senses) : Senses by host {
    override val combatTagTicks: Int get() = maxOf(host.combatTagTicks, session.defense.combatTagTicks)
    override val isCombatTagged: Boolean get() = combatTagTicks > 0
    override val hearts: Int? get() = session.defense.hearts ?: host.hearts
    override val economy: Economy? get() = host.economy?.let(session.trader.market::view)

    override fun isTeammate(entity: Entity): Boolean =
        host.isTeammate(entity) || entity is Player && session.config.party.isTrusted(entity.scoreboardName)

    override fun isOpponent(entity: Entity): Boolean = !isTeammate(entity) && host.isOpponent(entity)
}
