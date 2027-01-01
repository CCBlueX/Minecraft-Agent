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

import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import kotlin.math.abs

private const val SEARCH_RANGE = 96
private const val SPACING = 4
private const val ROOM = 200
private const val MIN_DISTANCE = 6.0
private const val MAX_DISTANCE = 12.0
private val DEPTHS = -40..40
private val MOBS = listOf(EntityType.ZOMBIE, EntityType.ZOMBIE, EntityType.SKELETON)

/**
 * Puts [player] into the open cave nearest to where it stands, with three monsters a few blocks off.
 *
 * @agent claude-opus-5-6
 */
internal fun enterCave(player: Player) {
    val cave = findCave(player.location.block) ?: error("no cave around")
    player.teleport(cave.location.toCenterLocation().subtract(0.0, 0.5, 0.0))
    val stands = cave.around(MAX_DISTANCE.toInt(), 3).filter { it.canStand() }
        .filter { it.location.distance(cave.location) in MIN_DISTANCE..MAX_DISTANCE }
    for ((index, type) in MOBS.withIndex()) {
        val stand = stands[stands.size * index / MOBS.size]
        cave.world.spawnEntity(stand.location.toCenterLocation().subtract(0.0, 0.5, 0.0), type)
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun findCave(start: Block): Block? = (0..SEARCH_RANGE step SPACING).firstNotNullOfOrNull { range ->
    val ring = (-range..range step SPACING).flatMap { dx ->
        (-range..range step SPACING).filter { maxOf(abs(dx), abs(it)) == range }.map { dx to it }
    }
    ring.firstNotNullOfOrNull { (dx, dz) -> findCave(start.world, start.x + dx, start.z + dz) }
}

/**
 * @agent claude-opus-5-6
 */
private fun findCave(world: World, x: Int, z: Int): Block? = DEPTHS.map { world.getBlockAt(x, it, z) }.firstOrNull {
    it.canStand() && it.lightFromSky.toInt() == 0 && it.around(4, 2).count(Block::isEmpty) > ROOM &&
        it.around(MAX_DISTANCE.toInt(), 3).count { stand ->
            stand.canStand() && stand.location.distance(it.location) in MIN_DISTANCE..MAX_DISTANCE
        } >= MOBS.size
}

/**
 * @agent claude-opus-5-6
 */
private fun Block.canStand(): Boolean =
    isEmpty && getRelative(BlockFace.UP).isEmpty && getRelative(BlockFace.DOWN).isSolid

/**
 * @agent claude-opus-5-6
 */
private fun Block.around(width: Int, height: Int): List<Block> = (-width..width).flatMap { dx ->
    (-height..height).flatMap { dy -> (-width..width).map { dz -> getRelative(dx, dy, dz) } }
}
