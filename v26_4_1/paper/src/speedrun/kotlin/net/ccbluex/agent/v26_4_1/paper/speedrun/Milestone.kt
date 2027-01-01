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

package net.ccbluex.agent.v26_4_1.paper.speedrun

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.EnderDragon
import org.bukkit.entity.Player

/**
 * What a run got to, as the columns of the table: seen on the player and its world, not told by the bot.
 *
 * @agent claude-opus-5-6
 */
internal enum class Milestone(private val condition: (Player) -> Boolean) {
    PICKAXE({ player -> player.carries { it.name.endsWith("_PICKAXE") } }),
    IRON({ player -> player.carries { it == Material.IRON_INGOT || it == Material.BUCKET } }),
    BUCKET({ player -> player.carries { it.name.endsWith("BUCKET") } }),
    IGNITER({ player -> player.carries { it == Material.FLINT_AND_STEEL || it == Material.FIRE_CHARGE } }),
    NETHER({ player -> player.world.environment == World.Environment.NETHER }),
    ROD({ player -> player.carries { it == Material.BLAZE_ROD } }),
    PEARL({ player -> player.carries { it == Material.ENDER_PEARL } }),
    EYE({ player -> player.carries { it == Material.ENDER_EYE } }),
    END({ player -> player.world.environment == World.Environment.THE_END }),
    DRAGON({ player ->
        player.world.environment == World.Environment.THE_END &&
            player.world.getEntitiesByClass(EnderDragon::class.java).any { it.health <= 0.0 }
    }),
    ;

    fun isReached(player: Player): Boolean = condition(player)
}

/**
 * @agent claude-opus-5-6
 */
private fun Player.carries(matches: (Material) -> Boolean): Boolean =
    inventory.contents.any { it != null && matches(it.type) }
