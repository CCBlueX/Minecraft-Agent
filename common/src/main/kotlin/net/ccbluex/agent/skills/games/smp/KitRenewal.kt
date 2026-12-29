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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.TradePlan
import net.ccbluex.agent.skills.market.buyFromMenu
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP combat-kit auditor and restocker: verifies armor durability and combat consumables (totems, golden
 * apples, ender pearls, firework rockets, obsidian blast cover and food), restocks from `/ec` and vault stash chests
 * first, then buys remaining essentials via `/shop` or fair-value-checked `/ah` while respecting budget reserves.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object KitRenewal {

    private const val MAX_MARKET_BUYS_PER_PASS = 8
    private const val STORAGE_OPEN_TIMEOUT_TICKS = 40

    /**
     * Audits [player]'s worn armor durability and carried PvP essentials against [options].
     */
    @JvmStatic
    @JvmOverloads
    public fun assess(player: Player, options: KitRenewalOptions = KitRenewalOptions()): KitReadiness =
        auditKitReadiness(player, options)

    /**
     * Remaining durability fraction in `0.0..1.0` for [stack]; returns `1.0` for undamageable items and `0.0` for
     * empty stacks.
     */
    @JvmStatic
    public fun durabilityRatio(stack: ItemStack): Double {
        if (stack.isEmpty) return 0.0
        if (!stack.isDamageableItem || stack.maxDamage <= 0) return 1.0
        return ((stack.maxDamage - stack.damageValue).toDouble() / stack.maxDamage).coerceIn(0.0, 1.0)
    }

    /**
     * Whether [stack] is a healthy armor piece (or elytra for [EquipmentSlot.CHEST]) fit for [slot] with at least
     * [minDurabilityRatio] remaining durability.
     */
    @JvmStatic
    public fun isHealthyArmor(stack: ItemStack, slot: EquipmentSlot, minDurabilityRatio: Double): Boolean {
        if (stack.isEmpty) return false
        val fitsSlot = GearScore.armorSlot(stack) == slot ||
            (slot == EquipmentSlot.CHEST && stack.`is`(Items.ELYTRA) && stack.canGlideUsing(slot))
        if (!fitsSlot) return false
        return durabilityRatio(stack) >= minDurabilityRatio.coerceIn(0.0, 1.0)
    }

    /**
     * Equips healthy replacement armor pieces already carried in inventory onto missing or damaged armor slots and
     * ensures an offhand totem when carried; returns how many armor pieces were newly equipped.
     */
    @JvmStatic
    @JvmOverloads
    public fun equipReplacementArmor(agent: Agent, options: KitRenewalOptions = KitRenewalOptions()): Int {
        val player = agent.body.player
        val inv = player.inventory
        val minDur = options.thresholds.minArmorDurabilityRatio
        var equipped = 0
        for (slot in GearScore.ARMOR_SLOTS) {
            val worn = player.getItemBySlot(slot)
            if (isHealthyArmor(worn, slot, minDur)) continue
            val candidateSlot = bestCarriedReplacementSlot(inv, slot, minDur) ?: continue
            swapArmorSlot(agent, candidateSlot, slot)
            equipped++
        }
        Combat.ensureOffhandTotem(agent)
        return equipped
    }

    /**
     * Selects the best affordable `/shop` or fair-value-checked `/ah` listing to satisfy [deficit] while preserving
     * [reserveBalance] and rejecting spoofed or overpriced `/ah` listings above [maxAuctionOverpayRatio].
     */
    @JvmStatic
    @JvmOverloads
    public fun selectMarketPurchase(
        deficit: KitDeficit,
        economy: Economy,
        fairValue: FairValueTracker? = null,
        reserveBalance: Double = 0.0,
        maxAuctionOverpayRatio: Double = 1.25,
        minArmorDurabilityRatio: Double = 0.25,
    ): TradePlan.Buy? {
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return null
        val match = kitItemMatch(deficit.kind, minDurability = minArmorDurabilityRatio)
        val candidates = economy.listings.filter { listing ->
            !listing.secondaryCurrency && !listing.stack.isEmpty &&
                listing.price > 0.0 && listing.price <= spendable && match.matches(listing.stack)
        }
        if (candidates.isEmpty()) return null
        val cheapestShopUnit = candidates
            .filter { it.source == ListingSource.SHOP }
            .minOfOrNull { it.price / it.stack.count }
        val safe = candidates.filter { listing ->
            isSafePurchaseListing(listing, fairValue, cheapestShopUnit, maxAuctionOverpayRatio)
        }
        val picked = pickBestListing(deficit.kind, safe) ?: return null
        return TradePlan.Buy(picked, "kit ${deficit.kind.name.lowercase()}")
    }

    /**
     * Runs one full kit-renewal pass: equips carried healthy armor, pulls missing essentials from `/ec` first and
     * reachable [stashChests] second, then buys remaining essentials via `/shop` or under-fair-value `/ah` while
     * honoring budget reserves.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun renewKit(
        agent: Agent,
        senses: Senses,
        options: Options,
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
        stashChests: List<BlockPos> = emptyList(),
        fairValue: FairValueTracker? = null,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): KitRenewalOutcome {
        if (!kitOptions.enabled || abort.asBoolean || senses.isCombatTagged) {
            return KitRenewalOutcome(0, 0, assess(agent.body.player, kitOptions))
        }
        val mendResult = if (
            kitOptions.mendWithXpBottles &&
            ArmorMaintenance.needsMendingRepair(agent.body.player, kitOptions.mendTriggerRatio)
        ) {
            ArmorMaintenance.mendArmorWithXpBottles(agent, senses, options, kitOptions, fairValue, abort = abort)
        } else {
            MendResult()
        }
        equipReplacementArmor(agent, kitOptions)
        var fromStorage = restockFromEnderChest(agent, senses, kitOptions, abort)
        equipReplacementArmor(agent, kitOptions)
        fromStorage += restockFromVaultChests(agent, senses, kitOptions, stashChests, abort)
        equipReplacementArmor(agent, kitOptions)
        val shulkerRes = ShulkerLogistics.unpackKitShulkers(agent, senses, kitOptions, abort)
        fromStorage += shulkerRes.itemsUnpacked
        val craftRes = KitCrafting.craftCombatSupplies(agent, kitOptions, abort)
        val marketBought = restockFromMarket(agent, senses, options, kitOptions, fairValue, abort)
        val fromMarket = mendResult.bottlesBought + marketBought
        equipReplacementArmor(agent, kitOptions)
        return KitRenewalOutcome(
            fromStorage = fromStorage,
            fromMarket = fromMarket,
            readiness = assess(agent.body.player, kitOptions),
            xpBottlesThrown = mendResult.bottlesThrown,
            durabilityMended = mendResult.durabilityRestored,
            suppliesCrafted = craftRes.totalSuppliesCrafted,
            kitShulkersUnpacked = shulkerRes.shulkersUnpacked,
        )
    }

    private suspend fun restockFromEnderChest(
        agent: Agent,
        senses: Senses,
        kitOptions: KitRenewalOptions,
        abort: BooleanSupplier,
    ): Int {
        val ecCmd = senses.commands.utility.enderChest ?: return 0
        if (assess(agent.body.player, kitOptions).isCombatReady || abort.asBoolean || senses.isCombatTagged) return 0
        agent.standStill()
        senses.sendCommand(ecCmd)
        val timedOut = tickConditional(STORAGE_OPEN_TIMEOUT_TICKS) {
            agent.takeMovement()
            abort.asBoolean || senses.isCombatTagged || !agent.body.player.isAlive || agent.body.containerMenu != null
        }
        val menu = if (!timedOut) agent.body.containerMenu else null
        if (menu == null) return 0
        return try {
            waitTicks(1)
            pullDeficitsFromOpenMenu(agent, menu, kitOptions, abort)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
    }

    private suspend fun restockFromVaultChests(
        agent: Agent,
        senses: Senses,
        kitOptions: KitRenewalOptions,
        stashChests: List<BlockPos>,
        abort: BooleanSupplier,
    ): Int {
        var pulled = 0
        for (chest in stashChests.distinct()) {
            val stop = assess(agent.body.player, kitOptions).isCombatReady ||
                abort.asBoolean || senses.isCombatTagged || !agent.body.player.isAlive
            if (stop) break
            pulled += pullFromSingleVaultChest(agent, chest, kitOptions, abort)
        }
        return pulled
    }

    private suspend fun pullFromSingleVaultChest(
        agent: Agent,
        chest: BlockPos,
        kitOptions: KitRenewalOptions,
        abort: BooleanSupplier,
    ): Int {
        if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        return try {
            pullDeficitsFromOpenMenu(agent, menu, kitOptions, abort)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
    }

    private suspend fun pullDeficitsFromOpenMenu(
        agent: Agent,
        menu: ContainerMenu,
        kitOptions: KitRenewalOptions,
        abort: BooleanSupplier,
    ): Int {
        val minDur = kitOptions.thresholds.minArmorDurabilityRatio
        var totalPulled = 0
        val deficits = assess(agent.body.player, kitOptions).deficits
        for (deficit in deficits) {
            if (abort.asBoolean || agent.body.containerMenu !== menu) break
            val match = kitItemMatch(deficit.kind, minDur)
            var left = deficit.missing
            val slots = menu.slots.filter { !it.isPlayerInventory && match.matches(it.item) }
                .sortedByDescending { GearScore.armorScore(it.item) }
            for (slot in slots) {
                if (left <= 0 || abort.asBoolean || agent.body.containerMenu !== menu || !hasFreeSlot(agent)) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
                val moved = (before - after).coerceAtLeast(0)
                totalPulled += moved
                left -= moved
            }
        }
        if (!abort.asBoolean && agent.body.containerMenu === menu) {
            ShulkerLogistics.pullMatchingKitShulkerFromMenu(agent, menu, kitOptions, abort)
        }
        return totalPulled
    }

    private suspend fun restockFromMarket(
        agent: Agent,
        senses: Senses,
        options: Options,
        kitOptions: KitRenewalOptions,
        fairValue: FairValueTracker?,
        abort: BooleanSupplier,
    ): Int {
        val economy = senses.economy ?: return 0
        val market = senses.commands.market
        if (market.shop == null && market.auction == null) return 0
        var bought = 0
        var attempts = 0
        while (attempts < MAX_MARKET_BUYS_PER_PASS && !abort.asBoolean && !senses.isCombatTagged) {
            val readiness = assess(agent.body.player, kitOptions)
            if (readiness.isCombatReady) break
            val plan = readiness.deficits.firstNotNullOfOrNull { deficit ->
                selectMarketPurchase(
                    deficit = deficit,
                    economy = economy,
                    fairValue = fairValue,
                    reserveBalance = options.economy.reserveBalance,
                    maxAuctionOverpayRatio = kitOptions.maxAuctionOverpayRatio,
                    minArmorDurabilityRatio = kitOptions.thresholds.minArmorDurabilityRatio,
                )
            } ?: break
            val count = buyKitListing(agent, senses, options, plan.listing, abort)
            attempts++
            if (count <= 0) break
            bought += count
            equipReplacementArmor(agent, kitOptions)
        }
        return bought
    }

    private suspend fun buyKitListing(
        agent: Agent,
        senses: Senses,
        options: Options,
        listing: Listing,
        abort: BooleanSupplier,
    ): Int {
        val market = senses.commands.market
        val command = if (listing.source == ListingSource.AUCTION) market.auction ?: market.shop else market.shop
        if (command == null) return 0
        val before = agent.body.player.inventory.countItem(listing.stack.item)
        val category = listing.category?.let { MenuButton.ByName(it) }
        val target = MenuButton.ByListing(
            item = ItemMatch.of(listing.stack.item),
            maxPrice = listing.price,
            seller = listing.seller,
            minCount = listing.stack.count,
        )
        val outcome = agent.buyFromMenu(
            openCommand = { senses.sendCommand(command) },
            category = category,
            target = target,
            spec = options.economy.shopMenu,
            abort = abort,
        )
        if (outcome !is MenuOutcome.Succeeded) return 0
        return (agent.body.player.inventory.countItem(listing.stack.item) - before).coerceAtLeast(0)
    }

    private fun isSafePurchaseListing(
        listing: Listing,
        fairValue: FairValueTracker?,
        cheapestShopUnit: Double?,
        maxOverpayRatio: Double,
    ): Boolean {
        if (listing.source != ListingSource.AUCTION) return true
        val unit = listing.price / listing.stack.count
        if (cheapestShopUnit != null && unit > cheapestShopUnit * maxOverpayRatio) return false
        if (fairValue == null) return true
        val est = fairValue.estimate(listing.stack.item)
        if (est == null || !est.isConfident) return false
        return !fairValue.isListingOverpriced(listing, maxOverpayRatio) &&
            !fairValue.isSpoofSpike(listing.stack.item, unit)
    }

    private fun pickBestListing(kind: KitNeedKind, listings: List<Listing>): Listing? {
        if (listings.isEmpty()) return null
        return if (kind in ARMOR_NEEDS) {
            listings.maxWithOrNull(
                compareBy<Listing> { GearScore.armorScore(it.stack) }
                    .thenByDescending { it.source == ListingSource.SHOP }
                    .thenBy { -it.price },
            )
        } else {
            listings.minWithOrNull(
                compareBy<Listing> { it.price / it.stack.count }
                    .thenBy { if (it.source == ListingSource.SHOP) 0 else 1 }
                    .thenBy { it.price },
            )
        }
    }

    private fun bestCarriedReplacementSlot(inv: Inventory, slot: EquipmentSlot, minDur: Double): Int? =
        (0 until Inventory.INVENTORY_SIZE)
            .filter { isHealthyArmor(inv.getItem(it), slot, minDur) }
            .maxByOrNull { GearScore.armorScore(inv.getItem(it)) }

    private fun swapArmorSlot(agent: Agent, sourceSlot: Int, target: EquipmentSlot) {
        val inv = agent.body.player.inventory
        val hotbar = if (sourceSlot < Inventory.SELECTION_SIZE) {
            sourceSlot
        } else {
            val spare = (0 until Inventory.SELECTION_SIZE).firstOrNull { inv.getItem(it).isEmpty } ?: SCRATCH_SLOT
            agent.body.swapWithHotbar(sourceSlot, spare)
            spare
        }
        agent.body.swapWithHotbar(GearScore.wornIndex(target), hotbar)
    }

    private fun hasFreeSlot(agent: Agent): Boolean =
        (0 until Inventory.INVENTORY_SIZE).any { agent.body.player.inventory.getItem(it).isEmpty }
}
