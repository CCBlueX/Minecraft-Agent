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

/**
 * What a bot counts besides the tasks it did.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class Stat {
    TELEPORTS,
    TELEPORTS_ABORTED,
    TELEPORT_REQUESTS_ACCEPTED,
    TELEPORT_REQUESTS_DENIED,
    TELEPORT_REQUESTS_EXPIRED,
    COMMANDS_HELD_BACK,
    COMMANDS_REJECTED,
    SERVER_EVENTS,
    ITEMS_SOLD,
    ITEMS_BOUGHT,
    ITEMS_STASHED,
    AUCTIONS_LISTED,
    TEAM_ALERTS,
    TOTEMS_RESTOCKED,
    SHULKERS_SAVED,
    HAZARDS_EVADED,
    TRAPS_ESCAPED,
    PORTAL_TRAPS_ESCAPED,
    VOID_RESCUES,
    BUFFS_USED,
    BLAST_COVERS_PLACED,
    SHIELDS_DISABLED,
    ELYTRA_ESCAPES,
    CHEST_SWAPS,
    UNDER_KITTED_FLEES,
    KIT_RESTORED,
    KIT_CRAFTED,
    KIT_BOUGHT,
    XP_BOTTLES_THROWN,
    MOBS_KILLED,
    SHULKER_ITEMS_PACKED,
}
