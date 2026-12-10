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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory

/**
 * Eats on the way, as [Options.canEat] lets it: once hungry the plain food that fills the most, then on until fed.
 * Only on the ground or riding, and never while the walk places or digs blocks, which need the hand: a meal started
 * before lets go of the food for them.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Snacking(private val context: NavigationContext) {

    private var hotbar = -1
    private var isEating = false
    private var isFeeding = false

    /**
     * One tick of eating; food outside the hotbar is swapped in once the player stands still.
     *
     * @agent claude-sonnet-5-5
     * @agent gemini-4-neon
     */
    fun tick(isBuilding: Boolean) {
        val body = context.body
        val player = body.player
        if (isEating) {
            if (!isBuilding && player.isUsingItem) {
                if (hotbar >= 0) body.selectHotbarSlot(hotbar)
                return
            }
            stop()
        }
        val hunger = player.foodData.foodLevel
        if (hunger >= FED) isFeeding = false
        if (!canStart(isBuilding, hunger)) {
            return
        }
        startEating(body, player.inventory.bestFoodSlot())
    }

    /**
     * Lets go of the active food item and hotbar slot, ending a meal not finished yet.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun stop() {
        val body = context.body
        if (isEating && body is AgentBody && body.isUsingItem) {
            body.releaseUsingItem()
        }
        isEating = false
        if (hotbar >= 0) {
            hotbar = -1
            body.releaseHotbarSlot()
        }
    }

    private fun canStart(isBuilding: Boolean, hunger: Int): Boolean {
        val player = context.body.player
        val ready = !isBuilding && !player.isUsingItem && !player.isInWater
        return context.options().canEat && (hunger <= HUNGRY || isFeeding) && ready &&
            (player.onGround() || player.isPassenger)
    }

    private fun startEating(body: Body, slot: Int) {
        if (slot < 0) {
            return
        }
        if (slot == Inventory.SLOT_OFFHAND) {
            if (body.useItem(InteractionHand.OFF_HAND)) {
                isEating = true
                isFeeding = true
            }
            return
        }
        if (!Inventory.isHotbarSlot(slot) && !context.canClickInventory) {
            context.shouldStand = true
            return
        }
        val held = if (Inventory.isHotbarSlot(slot)) {
            slot
        } else {
            body.player.inventory.suitableHotbarSlot.also { body.swapWithHotbar(slot, it) }
        }
        body.selectHotbarSlot(held)
        if (body.useItem(InteractionHand.MAIN_HAND)) {
            hotbar = held
            isEating = true
            isFeeding = true
        } else {
            body.releaseHotbarSlot()
        }
    }
}
