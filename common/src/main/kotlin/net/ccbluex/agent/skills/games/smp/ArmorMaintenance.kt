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
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.buyFromMenu
import net.ccbluex.agent.skills.slotOf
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
import java.util.function.BooleanSupplier
import kotlin.math.ceil

/**
 * Target chest-slot equipment mode for zero-drop combat vs mobility hot-swapping.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ChestMode {
    CHESTPLATE,
    ELYTRA,
}

/**
 * Summary of one out-of-combat XP-bottle Mending armor repair pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MendResult @JvmOverloads constructor(
    public val bottlesThrown: Int = 0,
    public val bottlesBought: Int = 0,
    public val durabilityRestored: Int = 0,
    public val isFullyMended: Boolean = false,
)

/**
 * Out-of-combat XP-bottle Mending repair and zero-drop chestplate/elytra hot-swapping for SMP survival and PvP:
 * repairs worn Mending armor in place by aiming at feet and throwing experience bottles instead of replacing expensive
 * enchanted armor sets, and switches cleanly between chestplate (melee/PvP) and elytra (disengage/void recovery).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object ArmorMaintenance {

    /**
     * Experience bottle item id used for in-place Mending repair.
     */
    @JvmField
    public val EXPERIENCE_BOTTLE: Item = Item.of("experience_bottle")

    /**
     * Mending enchantment key checked on worn armor and elytra pieces.
     */
    @JvmField
    public val MENDING: Enchantment = Enchantment.of("mending")

    private const val DURABILITY_PER_BOTTLE = 14.0
    private const val MAX_BOTTLES_PER_PASS = 64
    private const val FEET_PITCH = 88f
    private const val MIN_ELYTRA_DURABILITY = 0.05
    private const val MIN_CHESTPLATE_DURABILITY = 0.10

    /**
     * Whether [stack] carries the Mending enchantment.
     */
    @JvmStatic
    public fun hasMending(stack: ItemStack): Boolean = !stack.isEmpty && stack.getEnchantmentLevel(MENDING) > 0

    /**
     * Whether [player] wears at least one damaged Mending armor or elytra piece below [triggerRatio].
     */
    @JvmStatic
    @JvmOverloads
    public fun needsMendingRepair(player: Player, triggerRatio: Double = 0.60): Boolean {
        val threshold = triggerRatio.coerceIn(0.05, 0.99)
        return GearScore.ARMOR_SLOTS.any { slot ->
            val worn = player.getItemBySlot(slot)
            hasMending(worn) && worn.isDamageableItem && KitRenewal.durabilityRatio(worn) < threshold
        }
    }

    /**
     * Estimates how many experience bottles are needed to mend worn Mending armor up to [targetRatio].
     */
    @JvmStatic
    @JvmOverloads
    public fun estimateBottlesNeeded(player: Player, targetRatio: Double = 0.90): Int {
        val clampedTarget = targetRatio.coerceIn(0.10, 1.0)
        var missingDurability = 0
        for (slot in GearScore.ARMOR_SLOTS) {
            val worn = player.getItemBySlot(slot)
            if (!hasMending(worn) || !worn.isDamageableItem || worn.maxDamage <= 0) continue
            val desiredRemaining = (worn.maxDamage * clampedTarget).toInt()
            val currentRemaining = (worn.maxDamage - worn.damageValue).coerceAtLeast(0)
            missingDurability += (desiredRemaining - currentRemaining).coerceAtLeast(0)
        }
        if (missingDurability <= 0) return 0
        return ceil(missingDurability / DURABILITY_PER_BOTTLE).toInt().coerceIn(1, MAX_BOTTLES_PER_PASS)
    }

    /**
     * Selects the cheapest affordable `/shop` or fair-value-checked `/ah` experience-bottle listing within
     * [reserveBalance], returning null when none is available or safe.
     */
    @JvmStatic
    @JvmOverloads
    public fun selectXpBottleListing(
        economy: Economy,
        reserveBalance: Double = 0.0,
        fairValue: FairValueTracker? = null,
        maxOverpayRatio: Double = 1.25,
    ): Listing? {
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return null
        val candidates = economy.listings.filter { listing ->
            !listing.secondaryCurrency && !listing.stack.isEmpty &&
                listing.stack.`is`(EXPERIENCE_BOTTLE) &&
                listing.price > 0.0 && listing.price <= spendable
        }
        if (candidates.isEmpty()) return null
        val shopUnit = candidates
            .filter { it.source == ListingSource.SHOP }
            .minOfOrNull { it.price / it.stack.count }
        return candidates
            .filter { listing -> isSafeXpListing(listing, fairValue, shopUnit, maxOverpayRatio) }
            .minWithOrNull(
                compareBy<Listing> { it.price / it.stack.count }
                    .thenBy { if (it.source == ListingSource.SHOP) 0 else 1 }
                    .thenBy { it.price },
            )
    }

    /**
     * Repairs worn Mending armor out of combat by buying affordable experience bottles when needed, aiming at the
     * player's feet and throwing bottles until worn Mending pieces reach [kitOptions]'s target durability or run out.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun mendArmorWithXpBottles(
        agent: Agent,
        senses: Senses,
        options: Options = Options(),
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
        fairValue: FairValueTracker? = null,
        maxBottles: Int = MAX_BOTTLES_PER_PASS,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): MendResult {
        val player = agent.body.player
        if (!kitOptions.mendWithXpBottles || abort.asBoolean || senses.isCombatTagged) {
            return MendResult(isFullyMended = !needsMendingRepair(player, kitOptions.mendTriggerRatio))
        }
        val needed = minOf(estimateBottlesNeeded(player, kitOptions.mendTargetRatio), maxBottles.coerceAtLeast(1))
        if (needed <= 0) return MendResult(isFullyMended = true)
        var bought = 0
        if (player.inventory.countItem(EXPERIENCE_BOTTLE) < needed) {
            bought = buyNeededXpBottles(agent, senses, options, kitOptions, fairValue, needed, abort)
        }
        if (player.inventory.countItem(EXPERIENCE_BOTTLE) <= 0 || abort.asBoolean || senses.isCombatTagged) {
            val done = !needsMendingRepair(player, kitOptions.mendTriggerRatio)
            return MendResult(bottlesBought = bought, isFullyMended = done)
        }
        val damageBefore = totalMendingDamage(player)
        val thrown = throwXpBottlesAtFeet(agent, senses, kitOptions.mendTargetRatio, needed, abort)
        val restored = (damageBefore - totalMendingDamage(player)).coerceAtLeast(0)
        val fullyMended = !needsMendingRepair(player, kitOptions.mendTargetRatio)
        return MendResult(thrown, bought, restored, fullyMended)
    }

    /**
     * Whether [player] either wears or carries a usable elytra with at least [minDurability] remaining durability.
     */
    @JvmStatic
    @JvmOverloads
    public fun hasUsableElytra(player: Player, minDurability: Double = MIN_ELYTRA_DURABILITY): Boolean {
        val worn = player.getItemBySlot(EquipmentSlot.CHEST)
        if (worn.`is`(Items.ELYTRA) && KitRenewal.durabilityRatio(worn) >= minDurability) return true
        return findHealthyElytraSlot(player.inventory, minDurability) >= 0
    }

    /**
     * Inventory slot of the highest-score carried chestplate meeting [minDurability], or -1 if none is carried.
     */
    @JvmStatic
    @JvmOverloads
    public fun findBestChestplateSlot(inv: Inventory, minDurability: Double = MIN_CHESTPLATE_DURABILITY): Int =
        (0 until Inventory.INVENTORY_SIZE)
            .filter {
                val stack = inv.getItem(it)
                GearScore.armorSlot(stack) == EquipmentSlot.CHEST && KitRenewal.durabilityRatio(stack) >= minDurability
            }
            .maxByOrNull { GearScore.armorScore(inv.getItem(it)) } ?: -1

    /**
     * Inventory slot of the healthiest carried elytra meeting [minDurability], or -1 if none is carried.
     */
    @JvmStatic
    @JvmOverloads
    public fun findHealthyElytraSlot(inv: Inventory, minDurability: Double = MIN_ELYTRA_DURABILITY): Int =
        (0 until Inventory.INVENTORY_SIZE)
            .filter {
                val stack = inv.getItem(it)
                stack.`is`(Items.ELYTRA) && KitRenewal.durabilityRatio(stack) >= minDurability
            }
            .maxByOrNull { KitRenewal.durabilityRatio(inv.getItem(it)) } ?: -1

    /**
     * Zero-drop chest-slot hot-swap switching between combat chestplate ([ChestMode.CHESTPLATE]) and flight elytra
     * ([ChestMode.ELYTRA]); returns true when the chest slot changed.
     */
    @JvmStatic
    @JvmOverloads
    public fun swapChestTo(
        agent: Agent,
        mode: ChestMode,
        minDurability: Double = MIN_CHESTPLATE_DURABILITY,
    ): Boolean {
        val player = agent.body.player
        val worn = player.getItemBySlot(EquipmentSlot.CHEST)
        val alreadyMatches = when (mode) {
            ChestMode.CHESTPLATE -> GearScore.armorSlot(worn) == EquipmentSlot.CHEST &&
                KitRenewal.durabilityRatio(worn) >= minDurability
            ChestMode.ELYTRA -> worn.`is`(Items.ELYTRA) &&
                KitRenewal.durabilityRatio(worn) >= minOf(minDurability, MIN_ELYTRA_DURABILITY)
        }
        if (alreadyMatches) return false
        val inv = player.inventory
        val sourceSlot = when (mode) {
            ChestMode.CHESTPLATE -> findBestChestplateSlot(inv, minDurability)
            ChestMode.ELYTRA -> findHealthyElytraSlot(inv, minOf(minDurability, MIN_ELYTRA_DURABILITY))
        }
        if (sourceSlot < 0) return false
        val hotbar = if (sourceSlot < Inventory.SELECTION_SIZE) {
            sourceSlot
        } else {
            val spare = (0 until Inventory.SELECTION_SIZE).firstOrNull { inv.getItem(it).isEmpty } ?: SCRATCH_SLOT
            agent.body.swapWithHotbar(sourceSlot, spare)
            spare
        }
        agent.body.swapWithHotbar(GearScore.wornIndex(EquipmentSlot.CHEST), hotbar)
        return true
    }

    private suspend fun throwXpBottlesAtFeet(
        agent: Agent,
        senses: Senses,
        targetRatio: Double,
        limit: Int,
        abort: BooleanSupplier,
    ): Int {
        val player = agent.body.player
        var thrown = 0
        agent.standStill()
        try {
            repeat(2) {
                agent.body.look(ViewRotation(player.yRot, FEET_PITCH), LookPurpose.STEER)
                waitTicks(1)
            }
            while (thrown < limit && !abort.asBoolean && !senses.isCombatTagged && player.isAlive) {
                if (!needsMendingRepair(player, targetRatio)) break
                val slot = player.inventory.slotOf(ItemMatch.of(EXPERIENCE_BOTTLE))
                if (slot < 0) break
                val hotbar = agent.body.hold(slot)
                agent.body.selectHotbarSlot(hotbar)
                agent.body.look(ViewRotation(player.yRot, FEET_PITCH), LookPurpose.STEER)
                val before = player.inventory.countItem(EXPERIENCE_BOTTLE)
                val used = agent.body.useItem(InteractionHand.MAIN_HAND)
                if (used) agent.body.swing(InteractionHand.MAIN_HAND)
                waitTicks(2)
                val after = player.inventory.countItem(EXPERIENCE_BOTTLE)
                if (used || after < before) thrown++ else break
            }
            waitTicks(4)
        } finally {
            agent.body.releaseHotbarSlot()
        }
        return thrown
    }

    private suspend fun buyNeededXpBottles(
        agent: Agent,
        senses: Senses,
        options: Options,
        kitOptions: KitRenewalOptions,
        fairValue: FairValueTracker?,
        needed: Int,
        abort: BooleanSupplier,
    ): Int {
        val economy = senses.economy ?: return 0
        val market = senses.commands.market
        if (market.shop == null && market.auction == null) return 0
        var bought = 0
        var attempts = 0
        while (attempts < 4 && !abort.asBoolean && !senses.isCombatTagged &&
            agent.body.player.inventory.countItem(EXPERIENCE_BOTTLE) < needed
        ) {
            attempts++
            val gained = buySingleXpListing(agent, senses, economy, options, kitOptions, fairValue, abort)
            if (gained <= 0) break
            bought += gained
        }
        return bought
    }

    private suspend fun buySingleXpListing(
        agent: Agent,
        senses: Senses,
        economy: Economy,
        options: Options,
        kitOptions: KitRenewalOptions,
        fairValue: FairValueTracker?,
        abort: BooleanSupplier,
    ): Int {
        val listing = selectXpBottleListing(
            economy, options.economy.reserveBalance, fairValue, kitOptions.maxAuctionOverpayRatio,
        ) ?: return 0
        val market = senses.commands.market
        val command = (if (listing.source == ListingSource.AUCTION) market.auction ?: market.shop else market.shop)
            ?: return 0
        val before = agent.body.player.inventory.countItem(EXPERIENCE_BOTTLE)
        val target = MenuButton.ByListing(
            ItemMatch.of(EXPERIENCE_BOTTLE), listing.price, listing.seller, listing.stack.count,
        )
        val outcome = agent.buyFromMenu(
            openCommand = { senses.sendCommand(command) },
            category = listing.category?.let(MenuButton::ByName),
            target = target,
            spec = options.economy.shopMenu,
            abort = abort,
        )
        return if (outcome is MenuOutcome.Succeeded) {
            (agent.body.player.inventory.countItem(EXPERIENCE_BOTTLE) - before).coerceAtLeast(0)
        } else {
            0
        }
    }

    private fun isSafeXpListing(
        listing: Listing,
        fairValue: FairValueTracker?,
        shopUnit: Double?,
        maxOverpayRatio: Double,
    ): Boolean {
        if (listing.source != ListingSource.AUCTION) return true
        val unit = listing.price / listing.stack.count
        if (shopUnit != null && unit > shopUnit * maxOverpayRatio) return false
        if (fairValue == null) return true
        val est = fairValue.estimate(EXPERIENCE_BOTTLE)
        if (est == null || !est.isConfident) return false
        return !fairValue.isListingOverpriced(listing, maxOverpayRatio) &&
            !fairValue.isSpoofSpike(EXPERIENCE_BOTTLE, unit)
    }

    private fun totalMendingDamage(player: Player): Int = GearScore.ARMOR_SLOTS.sumOf { slot ->
        val worn = player.getItemBySlot(slot)
        if (hasMending(worn) && worn.isDamageableItem) worn.damageValue else 0
    }
}
