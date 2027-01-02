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
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.baseAttackSpeed

/**
 * The built-in [Gear]: every [CHECK_TICKS] it puts on the best piece the inventory has where it beats the worn one,
 * one swap per tick, and moves the best weapon into the hotbar. It waits while fighting, eating, using an item or
 * holding a container open, and stops for a swap as a player stops to open the inventory.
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
        val swap = betterPiece(agent, inventory) ?: weaponToHotbar(body.player)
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
     * The next swap towards the strongest better armor piece, skipping slots wearing what glides; null for none.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun betterPiece(agent: Agent, inventory: Inventory): Pair<Int, Int>? {
        val player = agent.body.player
        val bestSlot = (0 until Inventory.INVENTORY_SIZE).filter { slot ->
            val stack = inventory.getItem(slot)
            val armorSlot = GearScore.armorSlot(stack) ?: return@filter false
            val worn = player.getItemBySlot(armorSlot)
            !worn.canGlideUsing(armorSlot) && GearScore.armorScore(stack) > GearScore.armorScore(worn)
        }.maxByOrNull { GearScore.armorScore(inventory.getItem(it)) } ?: return null
        val armorSlot = GearScore.armorSlot(inventory.getItem(bestSlot)) ?: return null
        return if (bestSlot < Inventory.SELECTION_SIZE) {
            GearScore.wornIndex(armorSlot) to bestSlot
        } else {
            bestSlot to spareHotbarSlot(inventory)
        }
    }

    /** @agent claude-opus-5-6 */
    private fun weaponToHotbar(player: Player): Pair<Int, Int>? {
        val inventory = player.inventory
        val attackSpeed = player.baseAttackSpeed
        val best = inventory.bestSlot { GearScore.weaponScore(it, attackSpeed) }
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
