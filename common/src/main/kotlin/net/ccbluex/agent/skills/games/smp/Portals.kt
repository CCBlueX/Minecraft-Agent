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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block

private val NETHER_PORTAL: Block = Block.of("nether_portal")
private val END_PORTAL: Block = Block.of("end_portal")

/**
 * The random teleport [command], with the [menu] buttons that choose the dimension.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class RandomTeleport(val command: String, val menu: List<MenuButton>)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.randomTeleport(dimension: String): RandomTeleport? {
    val commands = senses.commands.teleport
    val command = commands.randomTeleport?.takeIf { it.isNotBlank() } ?: return null
    val menu = commands.dimensionRandomTeleport[dimension] ?: when {
        commands.randomTeleportMenu.isEmpty() -> emptyList()
        dimension == Level.NETHER -> listOf(MenuButton.ByName("Nether"))
        dimension == Level.END -> listOf(MenuButton.ByName("End"))
        else -> commands.randomTeleportMenu
    }
    return RandomTeleport(command, menu)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.teleportAway(): Boolean {
    val home = senses.commands.teleport.home
    if (home != null && teleport(home)) return true
    val random = randomTeleport(bases.dimension) ?: return false
    return teleport(random.command, random.menu)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.nearestPortal(feet: BlockPos, radius: Int): BlockPos? =
    nearestBlock(feet, radius, heights = -1..2) { _, state -> state.`is`(NETHER_PORTAL) || state.`is`(END_PORTAL) }

/**
 * Puts valuables into the ender chest before a portal takes the bot where it may lose them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val stashBeforePortal: Task = task(
    "PrePortalStash",
    retryTicks = 40,
    canUse = {
        !senses.isCombatTagged && senses.commands.utility.enderChest != null &&
            agent.body.level.nearestPortal(agent.body.player.blockPosition(), radius = 6) != null &&
            stashableSlots().isNotEmpty()
    },
) { stashValuables(chest = null) }
