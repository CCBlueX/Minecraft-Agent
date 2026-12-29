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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * Combat-kit requirement category audited by [KitRenewal].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class KitNeedKind {
    HELMET,
    CHESTPLATE,
    LEGGINGS,
    BOOTS,
    TOTEMS,
    GOLDEN_APPLES,
    ENDER_PEARLS,
    FIREWORK_ROCKETS,
    OBSIDIAN,
    FOOD,
}

/**
 * Minimum armor durability and combat-consumable thresholds required before entering PvP engagements.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitThresholds @JvmOverloads constructor(
    public val minArmorDurabilityRatio: Double = 0.25,
    public val minTotems: Int = 2,
    public val minGoldenApples: Int = 4,
    public val minEnderPearls: Int = 4,
    public val minFireworkRockets: Int = 8,
    public val minObsidian: Int = 8,
    public val minFood: Int = 16,
)

/**
 * Autonomous combat-kit renewal and under-kitted PvP avoidance settings for [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitRenewalOptions @JvmOverloads constructor(
    public val enabled: Boolean = true,
    public val thresholds: KitThresholds = KitThresholds(),
    public val requireFullArmor: Boolean = true,
    public val avoidPvpWhenUnderKitted: Boolean = true,
    public val maxAuctionOverpayRatio: Double = 1.25,
    public val retryCooldownTicks: Int = 60,
    public val mendWithXpBottles: Boolean = true,
    public val mendTriggerRatio: Double = 0.60,
    public val mendTargetRatio: Double = 0.90,
) {
    public companion object {
        @JvmField
        public val DISABLED: KitRenewalOptions = KitRenewalOptions(enabled = false)
    }
}

/**
 * One combat-kit shortage discovered by [KitRenewal.assess].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitDeficit(
    public val kind: KitNeedKind,
    public val missing: Int,
    public val reason: String,
)

/**
 * Result of auditing a player's worn armor durability and essential PvP consumables against [KitRenewalOptions].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitReadiness(
    public val isCombatReady: Boolean,
    public val deficits: List<KitDeficit>,
    public val damagedArmorSlots: Set<EquipmentSlot>,
)

/**
 * Result of executing one autonomous [KitRenewal.renewKit] cycle across `/ec`, vault chests and market listings.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitRenewalOutcome @JvmOverloads constructor(
    public val fromStorage: Int,
    public val fromMarket: Int,
    public val readiness: KitReadiness,
    public val xpBottlesThrown: Int = 0,
    public val durabilityMended: Int = 0,
    public val suppliesCrafted: Int = 0,
    public val kitShulkersUnpacked: Int = 0,
)

internal val ARMOR_NEEDS: Set<KitNeedKind> = setOf(
    KitNeedKind.HELMET,
    KitNeedKind.CHESTPLATE,
    KitNeedKind.LEGGINGS,
    KitNeedKind.BOOTS,
)

internal fun auditKitReadiness(player: Player, options: KitRenewalOptions): KitReadiness {
    val deficits = ArrayList<KitDeficit>()
    val damaged = LinkedHashSet<EquipmentSlot>()
    val minDur = options.thresholds.minArmorDurabilityRatio
    for (slot in GearScore.ARMOR_SLOTS) {
        val worn = player.getItemBySlot(slot)
        val kind = armorNeedKind(slot)
        if (worn.isEmpty) {
            if (options.requireFullArmor) {
                deficits += KitDeficit(kind, 1, "missing ${slot.name.lowercase()}")
                damaged += slot
            }
        } else if (!KitRenewal.isHealthyArmor(worn, slot, minDur)) {
            deficits += KitDeficit(kind, 1, "low durability ${slot.name.lowercase()}")
            damaged += slot
        }
    }
    auditKitConsumables(player, options.thresholds, deficits)
    return KitReadiness(deficits.isEmpty(), deficits, damaged)
}

internal fun kitItemMatch(kind: KitNeedKind, minDurability: Double): ItemMatch = when (kind) {
    KitNeedKind.HELMET -> ItemMatch { KitRenewal.isHealthyArmor(it, EquipmentSlot.HEAD, minDurability) }
    KitNeedKind.CHESTPLATE -> ItemMatch { KitRenewal.isHealthyArmor(it, EquipmentSlot.CHEST, minDurability) }
    KitNeedKind.LEGGINGS -> ItemMatch { KitRenewal.isHealthyArmor(it, EquipmentSlot.LEGS, minDurability) }
    KitNeedKind.BOOTS -> ItemMatch { KitRenewal.isHealthyArmor(it, EquipmentSlot.FEET, minDurability) }
    KitNeedKind.TOTEMS -> ItemMatch.of(Items.TOTEM_OF_UNDYING)
    KitNeedKind.GOLDEN_APPLES -> ItemMatch { it.`is`(Items.GOLDEN_APPLE) || it.`is`(Items.ENCHANTED_GOLDEN_APPLE) }
    KitNeedKind.ENDER_PEARLS -> ItemMatch.of(Items.ENDER_PEARL)
    KitNeedKind.FIREWORK_ROCKETS -> ItemMatch.of(Items.FIREWORK_ROCKET)
    KitNeedKind.OBSIDIAN -> ItemMatch.of(Items.OBSIDIAN)
    KitNeedKind.FOOD -> ItemMatch(Eat::isFood)
}

private fun auditKitConsumables(player: Player, t: KitThresholds, deficits: MutableList<KitDeficit>) {
    val inv = player.inventory
    addDeficit(deficits, KitNeedKind.TOTEMS, Combat.countTotems(player), t.minTotems, "low totems")
    val gapples = inv.countItem(Items.GOLDEN_APPLE) + inv.countItem(Items.ENCHANTED_GOLDEN_APPLE)
    addDeficit(deficits, KitNeedKind.GOLDEN_APPLES, gapples, t.minGoldenApples, "low golden apples")
    val pearls = inv.countItem(Items.ENDER_PEARL)
    addDeficit(deficits, KitNeedKind.ENDER_PEARLS, pearls, t.minEnderPearls, "low ender pearls")
    val rockets = inv.countItem(Items.FIREWORK_ROCKET)
    addDeficit(deficits, KitNeedKind.FIREWORK_ROCKETS, rockets, t.minFireworkRockets, "low rockets")
    addDeficit(deficits, KitNeedKind.OBSIDIAN, inv.countItem(Items.OBSIDIAN), t.minObsidian, "low obsidian")
    addDeficit(deficits, KitNeedKind.FOOD, countCarriedFood(inv), t.minFood, "low food")
}

private fun addDeficit(deficits: MutableList<KitDeficit>, kind: KitNeedKind, have: Int, min: Int, reason: String) {
    if (min > 0 && have < min) deficits += KitDeficit(kind, min - have, reason)
}

private fun armorNeedKind(slot: EquipmentSlot): KitNeedKind = when (slot) {
    EquipmentSlot.HEAD -> KitNeedKind.HELMET
    EquipmentSlot.CHEST -> KitNeedKind.CHESTPLATE
    EquipmentSlot.LEGS -> KitNeedKind.LEGGINGS
    else -> KitNeedKind.BOOTS
}

private fun countCarriedFood(inv: Inventory): Int =
    (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
        val stack = inv.getItem(slot)
        if (Eat.isFood(stack)) stack.count else 0
    }
