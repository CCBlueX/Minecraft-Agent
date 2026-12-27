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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * Combat consumable buff selected before or during an SMP engagement.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class BuffKind {
    ENCHANTED_GOLDEN_APPLE,
    GOLDEN_APPLE,
    FIRE_RESISTANCE,
    STRENGTH,
    SPEED,
}

/**
 * Pre-combat and mid-combat buffing helper: selects and consumes golden apples, enchanted golden apples, and
 * fire-resistance / strength / speed drinkable or splash potions under pressure or before forced fights.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object CombatBuffs {

    private val POTION_ITEM: Item = Item.of("potion")
    private const val RENEW_TICKS = 100
    private const val CRITICAL_HEALTH = 8f
    private const val PRESSURE_HEALTH = 14f
    private const val SPLASH_PITCH = 86f
    private const val SPLASH_READY_PITCH = 76f

    /**
     * Picks the highest-priority buff consumable to drink, splash or eat right now, or null when already buffed or
     * none is carried.
     */
    @JvmStatic
    @JvmOverloads
    public fun selectBuff(
        player: Player,
        inLavaOrFire: Boolean = false,
        underPressure: Boolean = false,
        engaging: Boolean = false,
        enemyCarriesFire: Boolean = false,
    ): Pair<BuffKind, Int>? {
        val fire = if (inLavaOrFire && !hasActive(player, MobEffects.FIRE_RESISTANCE)) {
            findFireResistanceSlot(player)
        } else {
            null
        }
        val pressure = if (underPressure) selectPressureApple(player) else null
        val engage = if (engaging) {
            selectEngagementPotion(player, enemyCarriesFire) ?: selectEngagementApple(player)
        } else {
            null
        }
        return fire ?: pressure ?: engage
    }

    /**
     * Finds a carried fire-resistance potion (preferred) or enchanted golden apple slot; null when none is carried.
     */
    @JvmStatic
    public fun findFireResistanceSlot(player: Player): Pair<BuffKind, Int>? {
        val potion = findPotionSlot(player, MobEffects.FIRE_RESISTANCE)
        if (potion >= 0) return BuffKind.FIRE_RESISTANCE to potion
        val egap = player.inventory.slotOf(ItemMatch.of(Items.ENCHANTED_GOLDEN_APPLE))
        return if (egap >= 0) BuffKind.ENCHANTED_GOLDEN_APPLE to egap else null
    }

    /**
     * Whether [stack] is a drinkable or splash potion granting [effect].
     */
    @JvmStatic
    public fun isPotionWith(stack: ItemStack, effect: MobEffect): Boolean {
        if (stack.isEmpty) return false
        val isPotionItem = stack.`is`(POTION_ITEM) || stack.`is`(Items.SPLASH_POTION)
        return isPotionItem && stack.potionEffects?.any { it.effect == effect } == true
    }

    /**
     * Whether the player is currently holding down a golden apple or drinkable potion to finish consuming it.
     */
    @JvmStatic
    public fun isConsumingBuff(agent: Agent): Boolean {
        if (!agent.body.isUsingItem) return false
        val item = agent.body.player.useItem
        return item.`is`(Items.GOLDEN_APPLE) || item.`is`(Items.ENCHANTED_GOLDEN_APPLE) || item.`is`(POTION_ITEM)
    }

    /**
     * Applies one tick of consuming the selected buff in [slot]: splashes downwards for splash potions or holds use
     * for golden apples and drinkable potions. Returns true when a consumable was used or started.
     */
    @JvmStatic
    public fun applyBuffStep(agent: Agent, kind: BuffKind, slot: Int): Boolean {
        val player = agent.body.player
        val stack = player.inventory.getItem(slot)
        if (stack.isEmpty) return false
        val hotbar = agent.body.hold(slot)
        agent.body.selectHotbarSlot(hotbar)
        if (stack.`is`(Items.SPLASH_POTION)) {
            agent.body.look(ViewRotation(player.yRot, SPLASH_PITCH), LookPurpose.AIM)
            if (agent.body.sentRotation.xRot >= SPLASH_READY_PITCH) {
                agent.body.useItem(InteractionHand.MAIN_HAND)
                agent.body.swing(InteractionHand.MAIN_HAND)
                agent.body.releaseHotbarSlot()
                return true
            }
            return false
        }
        val expectedItem = expectedItemFor(kind, stack)
        if (!agent.body.isUsingItem || !player.useItem.`is`(expectedItem)) {
            agent.body.startUsingItem(InteractionHand.MAIN_HAND)
        }
        return true
    }

    private fun selectPressureApple(player: Player): Pair<BuffKind, Int>? {
        val inv = player.inventory
        val critical = player.health <= CRITICAL_HEALTH
        if (critical || (player.health <= PRESSURE_HEALTH && player.absorptionAmount <= 0f)) {
            val egap = inv.slotOf(ItemMatch.of(Items.ENCHANTED_GOLDEN_APPLE))
            if (critical && egap >= 0 && !hasActive(player, MobEffects.RESISTANCE)) {
                return BuffKind.ENCHANTED_GOLDEN_APPLE to egap
            }
            val gapple = inv.slotOf(ItemMatch.of(Items.GOLDEN_APPLE))
            if (gapple >= 0 && (player.absorptionAmount <= 0f || critical)) {
                return BuffKind.GOLDEN_APPLE to gapple
            }
            if (egap >= 0 && player.absorptionAmount <= 0f) {
                return BuffKind.ENCHANTED_GOLDEN_APPLE to egap
            }
        }
        return null
    }

    private fun selectEngagementPotion(player: Player, enemyCarriesFire: Boolean): Pair<BuffKind, Int>? {
        if (enemyCarriesFire && !hasActive(player, MobEffects.FIRE_RESISTANCE)) {
            val fireRes = findPotionSlot(player, MobEffects.FIRE_RESISTANCE)
            if (fireRes >= 0) return BuffKind.FIRE_RESISTANCE to fireRes
        }
        if (!hasActive(player, MobEffects.STRENGTH)) {
            val strength = findPotionSlot(player, MobEffects.STRENGTH)
            if (strength >= 0) return BuffKind.STRENGTH to strength
        }
        if (!hasActive(player, MobEffects.SPEED)) {
            val speed = findPotionSlot(player, MobEffects.SPEED)
            if (speed >= 0) return BuffKind.SPEED to speed
        }
        return null
    }

    private fun selectEngagementApple(player: Player): Pair<BuffKind, Int>? {
        if (player.absorptionAmount > 0f && player.health > PRESSURE_HEALTH) return null
        val gapple = player.inventory.slotOf(ItemMatch.of(Items.GOLDEN_APPLE))
        if (gapple >= 0) return BuffKind.GOLDEN_APPLE to gapple
        if (player.health <= PRESSURE_HEALTH) {
            val egap = player.inventory.slotOf(ItemMatch.of(Items.ENCHANTED_GOLDEN_APPLE))
            if (egap >= 0) return BuffKind.ENCHANTED_GOLDEN_APPLE to egap
        }
        return null
    }

    private fun findPotionSlot(player: Player, effect: MobEffect): Int {
        val inv = player.inventory
        val drink = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            val stack = inv.getItem(it)
            stack.`is`(POTION_ITEM) && isPotionWith(stack, effect)
        }
        if (drink != null) return drink
        return (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            val stack = inv.getItem(it)
            stack.`is`(Items.SPLASH_POTION) && isPotionWith(stack, effect)
        } ?: -1
    }

    private fun hasActive(player: Player, effect: MobEffect): Boolean {
        val active = player.getEffect(effect) ?: return false
        return active.isInfiniteDuration || active.duration >= RENEW_TICKS
    }

    private fun expectedItemFor(kind: BuffKind, stack: ItemStack): Item = when (kind) {
        BuffKind.ENCHANTED_GOLDEN_APPLE -> Items.ENCHANTED_GOLDEN_APPLE
        BuffKind.GOLDEN_APPLE -> Items.GOLDEN_APPLE
        else -> stack.item
    }
}
