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

private val POTION: Item = Item.of("potion")

/**
 * What a bot eats, drinks or splashes for a fight: an [apple], or any potion with the [effect].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal enum class Buff(private val apple: Item?, private val effect: MobEffect) {
    ENCHANTED_GOLDEN_APPLE(Items.ENCHANTED_GOLDEN_APPLE, MobEffects.RESISTANCE),
    GOLDEN_APPLE(Items.GOLDEN_APPLE, MobEffects.ABSORPTION),
    FIRE_RESISTANCE(null, MobEffects.FIRE_RESISTANCE),
    STRENGTH(null, MobEffects.STRENGTH),
    SPEED(null, MobEffects.SPEED),
    ;

    fun slot(inventory: Inventory): Int {
        if (apple != null) return inventory.slotOf(ItemMatch.of(apple))
        val drink = inventory.slotOf { it.`is`(POTION) && it.isPotionOf(effect) }
        return if (drink >= 0) drink else inventory.slotOf { it.isPotionOf(effect) }
    }

    fun isCarried(player: Player): Boolean = slot(player.inventory) >= 0

    private fun isWanted(player: Player): Boolean {
        val active = player.getEffect(effect)
        val lasts = active != null && (active.isInfiniteDuration || active.duration >= 100)
        return !lasts && isCarried(player)
    }

    companion object {
        /**
         * The health under which a bot in a fight heals before anything else.
         */
        const val PRESSED_HEALTH: Float = 14f

        fun againstFire(player: Player): Buff? =
            listOf(FIRE_RESISTANCE, ENCHANTED_GOLDEN_APPLE).firstOrNull { it.isCarried(player) }

        fun healing(player: Player): Buff? {
            val isCritical = player.health <= 8f
            val isUnshielded = player.absorptionAmount <= 0f
            return when {
                !isCritical && (player.health > PRESSED_HEALTH || !isUnshielded) -> null
                isCritical && ENCHANTED_GOLDEN_APPLE.isWanted(player) -> ENCHANTED_GOLDEN_APPLE
                GOLDEN_APPLE.isCarried(player) -> GOLDEN_APPLE
                isUnshielded && ENCHANTED_GOLDEN_APPLE.isCarried(player) -> ENCHANTED_GOLDEN_APPLE
                else -> null
            }
        }

        fun fighting(player: Player, threat: Player): Buff? {
            val held = listOf(threat.mainHandItem, threat.offhandItem)
            val bringsFire = held.any { it.`is`(Items.LAVA_BUCKET) } || held.first().`is`(Items.FLINT_AND_STEEL)
            return when {
                bringsFire && FIRE_RESISTANCE.isWanted(player) -> FIRE_RESISTANCE
                STRENGTH.isWanted(player) -> STRENGTH
                SPEED.isWanted(player) -> SPEED
                player.absorptionAmount > 0f && player.health > PRESSED_HEALTH -> null
                GOLDEN_APPLE.isCarried(player) -> GOLDEN_APPLE
                player.health <= PRESSED_HEALTH && ENCHANTED_GOLDEN_APPLE.isCarried(player) -> ENCHANTED_GOLDEN_APPLE
                else -> null
            }
        }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun ItemStack.isPotionOf(effect: MobEffect): Boolean =
    (`is`(POTION) || `is`(Items.SPLASH_POTION)) && potionEffects?.any { it.effect == effect } == true

/**
 * One tick of taking [buff]; false while a splash potion still waits for the look at the feet.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Agent.take(buff: Buff): Boolean {
    val player = body.player
    val slot = buff.slot(player.inventory)
    if (slot < 0) return false
    val stack = player.inventory.getItem(slot)
    body.hold(slot)
    if (stack.`is`(Items.SPLASH_POTION)) {
        if (!lookDown()) return false
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
        body.releaseHotbarSlot()
    } else if (!body.isUsingItem || !player.useItem.`is`(stack.item)) {
        body.startUsingItem(InteractionHand.MAIN_HAND)
    }
    return true
}
