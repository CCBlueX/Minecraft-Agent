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

package net.ccbluex.agent.skills.gear

import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.HOTBAR_SLOTS
import net.ccbluex.agent.skills.INVENTORY_SLOTS
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.world.entity.Inventory

/**
 * The built-in [Gear]: every [CHECK_TICKS] it puts on the best piece the inventory has where it beats the worn one,
 * one swap per tick, and moves the best weapon into the hotbar. It waits while the hands or a container are busy, and
 * stops for a swap as a player stops to open the inventory, unless the keys are taken for something else.
 *
 * @agent claude-opus-5-5
 */
internal class Wardrobe : Gear {

    private var nextCheck = 0L
    private var dressing = false

    override fun tick(agent: Agent) {
        val body = agent.body
        if (!dressing && agent.ticks < nextCheck) return
        if (body.isUsingItem || body.containerMenu != null || agent.skills.eat?.wantsToEat == true) return
        nextCheck = agent.ticks + CHECK_TICKS

        val inventory = body.player.inventory
        val swap = betterPiece(agent, inventory) ?: weaponToHotbar(inventory)
        dressing = swap != null
        if (swap == null) return
        if (!agent.navigator.canClickInventory) {
            agent.takeMovement()
            return
        }
        agent.logger.debug("Gear swaps slot {} with hotbar slot {}", swap.first, swap.second)
        body.swapWithHotbar(swap.first, swap.second)
    }

    /**
     * The next swap towards a better piece, as the inventory slot and the hotbar slot it swaps with; null for none.
     */
    private fun betterPiece(agent: Agent, inventory: Inventory): Pair<Int, Int>? {
        val player = agent.body.player
        for (slot in 0 until INVENTORY_SLOTS) {
            val stack = inventory.getItem(slot)
            val armorSlot = GearScore.armorSlot(stack) ?: continue
            if (GearScore.armorScore(stack) <= GearScore.armorScore(player.getItemBySlot(armorSlot))) continue
            // From outside the hotbar it goes into the hotbar first, and onto the body from there the next tick
            return if (slot < HOTBAR_SLOTS) GearScore.wornIndex(armorSlot) to slot else slot to spareHotbarSlot(inventory)
        }
        return null
    }

    private fun weaponToHotbar(inventory: Inventory): Pair<Int, Int>? {
        val best = inventory.bestSlot(GearScore::weaponScore)
        if (best < HOTBAR_SLOTS || best >= INVENTORY_SLOTS) return null
        return best to spareHotbarSlot(inventory)
    }

    /**
     * An empty hotbar slot that is not selected, else the scratch slot, else the one next to it.
     */
    private fun spareHotbarSlot(inventory: Inventory): Int {
        val selected = inventory.selectedSlot
        return (0 until HOTBAR_SLOTS).firstOrNull { it != selected && inventory.getItem(it).isEmpty }
            ?: if (selected != SCRATCH_SLOT) SCRATCH_SLOT else SCRATCH_SLOT - 1
    }

    private companion object {
        const val CHECK_TICKS = 20
    }
}
