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
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items

/**
 * The built-in [Gear]: every [CHECK_TICKS] it puts on the best piece the inventory has where it beats the worn one,
 * one swap per tick, moves the best weapon into the hotbar and a shield into the empty off hand. It waits while
 * fighting, eating, using an item or holding a container open, and stops for a swap as a player stops to open the
 * inventory.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Wardrobe : Gear {

    private var nextCheck = 0L
    private var dressing = false

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(agent: Agent) {
        val body = agent.body
        if (!dressing && agent.ticks < nextCheck) return
        val busy = body.isUsingItem || body.containerMenu != null ||
            agent.skills.eat?.wantsToEat == true || agent.skills.fight?.target != null
        if (busy) return
        nextCheck = agent.ticks + CHECK_TICKS

        val inventory = body.player.inventory
        val shield = shieldForOffhand(inventory)
        val swap = if (shield != null) null else betterPiece(agent, inventory) ?: weaponToHotbar(inventory)
        dressing = shield != null || swap != null
        if (!dressing) return
        if (!agent.navigator.canClickInventory) {
            agent.takeMovement()
            return
        }
        if (swap == null) {
            shield?.let(body::swapWithOffhand)
            return
        }
        agent.logger.debug("Gear swaps slot {} with hotbar slot {}", swap.first, swap.second)
        body.swapWithHotbar(swap.first, swap.second)
    }

    /**
     * The shield to carry in the off hand, where raising it does not reset the attack as a change of the held item
     * does; null while that hand or a totem needs it.
     *
     * @agent claude-opus-5-6
     */
    private fun shieldForOffhand(inventory: Inventory): Int? {
        if (!inventory.getItem(Inventory.SLOT_OFFHAND).isEmpty) return null
        if (inventory.countItem(Items.TOTEM_OF_UNDYING) > 0) return null
        return (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(Items.SHIELD) }
    }

    /**
     * The next swap towards the strongest better armor piece, skipping slots wearing an elytra; null for none.
     *
     * @agent gemini-4-neon
     */
    private fun betterPiece(agent: Agent, inventory: Inventory): Pair<Int, Int>? {
        val player = agent.body.player
        val bestSlot = (0 until Inventory.INVENTORY_SIZE).filter { slot ->
            val stack = inventory.getItem(slot)
            val armorSlot = GearScore.armorSlot(stack) ?: return@filter false
            val worn = player.getItemBySlot(armorSlot)
            !worn.`is`(Items.ELYTRA) && GearScore.armorScore(stack) > GearScore.armorScore(worn)
        }.maxByOrNull { GearScore.armorScore(inventory.getItem(it)) } ?: return null
        val armorSlot = GearScore.armorSlot(inventory.getItem(bestSlot)) ?: return null
        return if (bestSlot < Inventory.SELECTION_SIZE) {
            GearScore.wornIndex(armorSlot) to bestSlot
        } else {
            bestSlot to spareHotbarSlot(inventory)
        }
    }

    private fun weaponToHotbar(inventory: Inventory): Pair<Int, Int>? {
        val best = inventory.bestSlot(GearScore::weaponScore)
        if (best < Inventory.SELECTION_SIZE || best >= Inventory.INVENTORY_SIZE) return null
        return best to spareHotbarSlot(inventory)
    }

    /**
     * An empty hotbar slot that is not selected, else the scratch slot, else the one next to it.
     */
    private fun spareHotbarSlot(inventory: Inventory): Int {
        val selected = inventory.selectedSlot
        return (0 until Inventory.SELECTION_SIZE).firstOrNull { it != selected && inventory.getItem(it).isEmpty }
            ?: if (selected != SCRATCH_SLOT) SCRATCH_SLOT else SCRATCH_SLOT - 1
    }

    private companion object {
        const val CHECK_TICKS = 20
    }
}
