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

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import kotlin.math.ceil

/**
 * @agent claude-opus-5-6
 */
internal val EXPERIENCE_BOTTLE: Item = Item.of("experience_bottle")

private val MENDING = Enchantment.of("mending")
private const val LOOK_DOWN = 88f

/**
 * How much of its durability is left, from 0 to 1: 1 for what never breaks, 0 for nothing.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val ItemStack.durabilityRatio: Double
    get() = when {
        isEmpty -> 0.0
        !isDamageableItem || maxDamage <= 0 -> 1.0
        else -> ((maxDamage - damageValue).toDouble() / maxDamage).coerceIn(0.0, 1.0)
    }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val ItemStack.hasMending: Boolean get() = !isEmpty && getEnchantmentLevel(MENDING) > 0

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun ItemStack.isHealthyArmor(slot: EquipmentSlot, minDurability: Double): Boolean {
    val isWorn = GearScore.armorSlot(this) == slot
    val isElytra = slot == EquipmentSlot.CHEST && `is`(Items.ELYTRA) && canGlideUsing(slot)
    return (isWorn || isElytra) && durabilityRatio >= minDurability
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal enum class ChestMode(private val minDurability: Double) {
    CHESTPLATE(0.10),
    ELYTRA(0.05),
    ;

    fun matches(stack: ItemStack): Boolean {
        val isRightItem = when (this) {
            CHESTPLATE -> GearScore.armorSlot(stack) == EquipmentSlot.CHEST
            ELYTRA -> stack.`is`(Items.ELYTRA)
        }
        return isRightItem && stack.durabilityRatio >= minDurability
    }
}

/**
 * Wears the best carried piece of [mode]; false when one is worn already or none is carried.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Agent.swapChestTo(mode: ChestMode): Boolean {
    val player = body.player
    if (mode.matches(player.getItemBySlot(EquipmentSlot.CHEST))) return false
    val slot = player.inventory.bestArmor(mode::matches) ?: return false
    wear(slot, EquipmentSlot.CHEST)
    return true
}

/**
 * @agent claude-opus-5-6
 */
internal fun Session.swapChestTo(mode: ChestMode): Boolean =
    agent.swapChestTo(mode).also { if (it) record(Stat.CHEST_SWAPS) }

/**
 * Replaces missing and worn out armor with the best carried pieces, and puts a totem into the offhand.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Agent.wearHealthyArmor(minDurability: Double) {
    val player = body.player
    for (slot in GearScore.ARMOR_SLOTS) {
        if (player.getItemBySlot(slot).isHealthyArmor(slot, minDurability)) continue
        player.inventory.bestArmor { it.isHealthyArmor(slot, minDurability) }?.let { wear(it, slot) }
    }
    if (player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)) return
    val totem = player.inventory.stacks.indexOfFirst { it.`is`(Items.TOTEM_OF_UNDYING) }
    if (totem >= 0) body.swapWithOffhand(totem)
}

private fun Inventory.bestArmor(matches: (ItemStack) -> Boolean): Int? = stacks.withIndex()
    .filter { matches(it.value) }
    .maxWithOrNull(compareBy({ GearScore.armorScore(it.value) }, { it.value.durabilityRatio }))
    ?.index

private fun Agent.wear(slot: Int, target: EquipmentSlot) {
    val inventory = body.player.inventory
    val hotbar = if (Inventory.isHotbarSlot(slot)) {
        slot
    } else {
        (0 until Inventory.SELECTION_SIZE).firstOrNull { inventory.getItem(it).isEmpty } ?: SCRATCH_SLOT
    }
    if (hotbar != slot) body.swapWithHotbar(slot, hotbar)
    body.swapWithHotbar(GearScore.wornIndex(target), hotbar)
}

private fun Player.mendableArmor(): List<ItemStack> = GearScore.ARMOR_SLOTS.map { getItemBySlot(it) }
    .filter { it.hasMending && it.isDamageableItem && it.maxDamage > 0 }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Player.needsMending(belowRatio: Double): Boolean =
    mendableArmor().any { it.durabilityRatio < belowRatio }

private fun Player.bottlesToMend(targetRatio: Double): Int {
    val missing = mendableArmor().sumOf {
        ((it.maxDamage * targetRatio).toInt() - (it.maxDamage - it.damageValue)).coerceAtLeast(0)
    }
    return ceil(missing / 14.0).toInt().coerceAtMost(64)
}

/**
 * Buys the experience bottles the worn Mending armor needs and throws them at the own feet; how many it threw.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.mendArmor(kit: KitOptions): Int {
    val needed = agent.body.player.bottlesToMend(kit.mendTargetRatio)
    var purchases = 0
    while (purchases < 4 && carried(EXPERIENCE_BOTTLE) < needed && !abort.asBoolean) {
        val offer = kitOffer(kit, ItemMatch.of(EXPERIENCE_BOTTLE)) ?: break
        if (buyForKit(offer) == 0) break
        purchases++
    }
    val thrown = if (carried(EXPERIENCE_BOTTLE) > 0) throwBottles(needed, kit.mendTargetRatio) else 0
    record(Stat.XP_BOTTLES_THROWN, thrown)
    return thrown
}

private suspend fun Session.throwBottles(limit: Int, targetRatio: Double): Int {
    val body = agent.body
    val player = body.player
    var thrown = 0
    agent.standStill()
    try {
        repeat(2) {
            body.look(ViewRotation(player.yRot, LOOK_DOWN), LookPurpose.STEER)
            waitTicks(1)
        }
        while (thrown < limit && !abort.asBoolean && player.needsMending(targetRatio)) {
            val before = carried(EXPERIENCE_BOTTLE)
            if (before == 0) break
            body.hold(player.inventory.slotOf(ItemMatch.of(EXPERIENCE_BOTTLE)))
            body.look(ViewRotation(player.yRot, LOOK_DOWN), LookPurpose.STEER)
            val isUsed = body.useItem(InteractionHand.MAIN_HAND)
            if (isUsed) body.swing(InteractionHand.MAIN_HAND)
            waitTicks(2)
            if (!isUsed && carried(EXPERIENCE_BOTTLE) >= before) break
            thrown++
        }
        waitTicks(4)
    } finally {
        body.releaseHotbarSlot()
    }
    return thrown
}
