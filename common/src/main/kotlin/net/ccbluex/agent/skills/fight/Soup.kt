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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * Under 12 health: a stew from the hotbar used, and with [Rules.instantSoup] the bowl dropped the tick after; on
 * a server without instant soup the stew is eaten. An empty hotbar is refilled from the inventory first, backing off
 * for the moment that takes.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Soup : Technique(Skill.SOUP, 75, 2) {

    private enum class Step { USE, EAT, DROP, REFILL }

    private var step = Step.USE
    private var stepAt = 0L
    private var refill = 0

    override val heals: Boolean
        get() = true

    override fun can(fight: BuiltInFight): Boolean {
        if (fight.eatWanted || fight.body.isUsingItem || !fight.hands.has(::isStew)) return false
        val low = fight.player.health <= LOW_HEALTH * fight.style.heal
        return low || hotbarStews(fight) == 0 && fight.distance() > REFILL_DISTANCE
    }

    private fun isStew(stack: ItemStack) = stack.isOf(Items.MUSHROOM_STEW)

    private fun hotbarStews(fight: BuiltInFight) =
        (0 until Inventory.SELECTION_SIZE).count { isStew(fight.hands.stack(it)) }

    override fun begin(fight: BuiltInFight) {
        if (fight.body.isUsingItem) fight.body.releaseUsingItem()
        if (hotbarStews(fight) == 0) {
            step(fight, Step.REFILL)
            refill = fight.slow(12, 40)
            return
        }
        fight.hands.hold(::isStew)
        step(fight, Step.USE)
    }

    private fun step(fight: BuiltInFight, step: Step) {
        this.step = step
        stepAt = fight.tick
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        return when (step) {
            Step.USE -> tickUse(fight)
            Step.EAT -> {
                fight.moveControlled = true
                fight.backOff()
                val longest = fight.hands.mainHand.consumeTicks + 8
                fight.body.isUsingItem && fight.tick - stepAt < longest || fight.tick - stepAt <= 3
            }
            Step.DROP -> {
                val slot = fight.player.inventory.selectedSlot
                if (fight.hands.stack(slot).isOf(Items.BOWL)) fight.body.drop(slot, true)
                false
            }
            Step.REFILL -> {
                fight.moveControlled = true
                fight.backOff()
                moveStewToHotbar(fight)
                fight.tick - stepAt < refill
            }
        }
    }

    private fun tickUse(fight: BuiltInFight): Boolean {
        if (!fight.hands.mainHand.isOf(Items.MUSHROOM_STEW)) return false
        if (fight.rules.instantSoup) {
            fight.hands.use()
            step(fight, Step.DROP)
        } else {
            fight.body.startUsingItem(InteractionHand.MAIN_HAND)
            step(fight, Step.EAT)
        }
        return true
    }

    /**
     * One stew from the inventory onto an empty or bowl-holding hotbar slot, a click a tick as by hand.
     */
    private fun moveStewToHotbar(fight: BuiltInFight) {
        val free = (0 until Inventory.SELECTION_SIZE).firstOrNull {
            fight.hands.stack(it).let { stack -> stack.isEmpty || stack.isOf(Items.BOWL) }
        } ?: return
        val stew = (Inventory.SELECTION_SIZE until Inventory.INVENTORY_SIZE)
            .firstOrNull { isStew(fight.hands.stack(it)) } ?: return
        if (fight.hands.stack(free).isOf(Items.BOWL)) fight.body.drop(free, true)
        fight.body.swapWithHotbar(stew, free)
    }

    override fun end(fight: BuiltInFight) {
        if (step == Step.EAT) fight.body.releaseUsingItem()
        fight.hands.holdPrimary()
    }

    private companion object {
        /**
         * Health, not a share: stews heal a fixed 3.5 hearts.
         */
        const val LOW_HEALTH = 12.0
        const val REFILL_DISTANCE = 4.0
    }
}
