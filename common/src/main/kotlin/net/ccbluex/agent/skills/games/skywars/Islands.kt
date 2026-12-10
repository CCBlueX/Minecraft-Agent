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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.skills.games.centroidOrNull

private const val MIN_MIDDLE_CHESTS = 6
private const val MIDDLE_DROP = 200
private val BRIDGE_AXES = listOf(1.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to -1.0)

/**
 * On the own island, a cage's island, the middle, or a wide ground island when cages are unknown.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.onIsland(at: Vec3): Boolean {
    val margin = SkyWars.ISLAND_RADIUS + 2
    if (startedAt >= 0 && at.horizontalDistanceTo(island) <= margin) return true
    if (middle()?.let { it.horizontalDistanceTo(at) <= margin } == true) return true
    val cages = senses.cages
    if (cages.isNotEmpty()) return cages.any { it.horizontalDistanceTo(at) <= margin }
    if (chestIslands().any { it.horizontalDistanceTo(at) <= margin }) return true
    return isWideGround(at)
}

/**
 * Whether the player stands on a narrow bridge over void outside any island.
 *
 * @agent gemini-4-neon
 */
internal fun Round.isOnNarrowBridge(): Boolean {
    val pos = player.position()
    if (onIsland(pos) || !player.onGround()) return false
    val top = pos.y + 1.0
    if (WayCost.isVoidBelow(terrain, pos.x, top, pos.z)) return false
    return BRIDGE_AXES.any { (dx, dz) ->
        WayCost.isVoidBelow(terrain, pos.x + dx, top, pos.z + dz) &&
            WayCost.isVoidBelow(terrain, pos.x - dx, top, pos.z - dz)
    }
}

private fun Round.isWideGround(at: Vec3): Boolean {
    val top = at.y + 1.0
    for (dx in -1..1) {
        for (dz in -1..1) {
            if (WayCost.isVoidBelow(terrain, at.x + dx, top, at.z + dz)) return false
        }
    }
    return true
}

/**
 * The ground of the middle island, under the host's middle point or the middle of all chests.
 *
 * @agent claude-opus-5-5
 */
internal fun Round.middle(): Vec3? {
    middleGround?.let { return it }
    val point = senses.middle ?: chestMiddle() ?: return null
    return terrain.groundUnder(Mth.floor(point.x), Mth.floor(point.y), Mth.floor(point.z), MIDDLE_DROP)
        ?.also { middleGround = it }
}

private fun Round.chestMiddle(): Vec3? {
    val chests = senses.chests
    if (chests.size < MIN_MIDDLE_CHESTS) return null
    return chests.map { Vec3(it.x + 0.5, it.y + 1.0, it.z + 0.5) }.centroidOrNull()
}

/**
 * The centres of the groups of chests outside the middle, each chest within [SkyWars.ISLAND_RADIUS] of its group's
 * first one.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.chestIslands(): List<Vec3> {
    val middle = middleChests().toSet()
    val groups = ArrayList<MutableList<Vec3>>()
    for (pos in senses.chests) {
        if (pos in middle) continue
        val at = Vec3.atBottomCenterOf(pos)
        groups.firstOrNull { it[0].horizontalDistanceTo(at) <= SkyWars.ISLAND_RADIUS }?.add(at)
            ?: groups.add(mutableListOf(at))
    }
    return groups.mapNotNull { it.centroidOrNull() }
}
