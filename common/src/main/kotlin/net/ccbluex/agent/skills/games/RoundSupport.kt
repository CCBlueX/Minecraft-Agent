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

package net.ccbluex.agent.skills.games

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.world.entity.Inventory

/**
 * Adds [positions] to the agent's loot chests and resets them once [refills] rises past [knownRefills]; returns the
 * updated refill count.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.syncChests(
    positions: Collection<BlockPos>,
    refills: Int,
    knownRefills: Int,
    secondsToRefill: Int?,
): Int {
    val chests = skills.loot?.chests ?: return knownRefills
    val known = chests.all
    for (pos in positions) {
        if (pos !in known) chests.add(pos)
    }
    var updated = knownRefills
    if (refills > knownRefills) {
        updated = refills
        chests.refilled()
    }
    chests.secondsToRefill = secondsToRefill
    return updated
}

/**
 * Holds the best carried weapon in the main hand, waiting to stand still when swapping from outside the hotbar;
 * the hotbar slot selected, or -1 when none is carried or inventory clicks must wait.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.holdWeapon(): Int {
    val inventory = body.player.inventory
    val best = inventory.bestSlot(GearScore::weaponScore)
    val slot = if (best in 0 until Inventory.INVENTORY_SIZE) {
        best
    } else {
        (0 until Inventory.INVENTORY_SIZE).maxByOrNull { GearScore.weaponScore(inventory.getItem(it)) } ?: -1
    }
    if (slot < 0 || GearScore.weaponScore(inventory.getItem(slot)) <= 0.0) return -1
    if (slot >= Inventory.SELECTION_SIZE && !navigator.canClickInventory) {
        takeMovement()
        return -1
    }
    return body.hold(slot)
}

/**
 * The arithmetic mean of these points, or null when empty.
 *
 * @agent gemini-4-neon
 */
internal fun Iterable<Vec3>.centroidOrNull(): Vec3? {
    var x = 0.0
    var y = 0.0
    var z = 0.0
    var count = 0
    for (point in this) {
        x += point.x
        y += point.y
        z += point.z
        count++
    }
    if (count == 0) return null
    val scale = 1.0 / count
    return Vec3(x * scale, y * scale, z * scale)
}
