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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import java.util.function.BooleanSupplier

/**
 * Summary of unpacking a carried filled shulker box for market liquidation or combat-kit renewal.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ShulkerUnpackResult @JvmOverloads constructor(
    public val shulkersUnpacked: Int = 0,
    public val itemsUnpacked: Int = 0,
    public val shulkersRecovered: Int = 0,
) {
    /**
     * Whether any items were unpacked from a shulker box.
     */
    public val didWork: Boolean
        get() = itemsUnpacked > 0
}

/**
 * Shulker-box liquidation and combat-kit unpacking helpers for SMP sessions: automatically unpacks carried bulk
 * commodity/grinder shulker boxes when category sell multipliers surge or lucrative buy orders appear, and unpacks
 * spare PvP kit shulker boxes from `/ec` or inventory during [KitRenewal] — always mining and recovering the shulker
 * box back into inventory so zero shulkers are lost.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object ShulkerLogistics {

    private const val DEFAULT_SURGE_MULTIPLIER = 1.5
    private const val DEFAULT_ORDER_BONUS = 1.25
    private const val PICKUP_WAIT_TICKS = 24

    /**
     * Whether [stack] is a filled commodity/grinder shulker box containing sellable bulk items and no protected PvP
     * valuables, with at least one contained item enjoying a boosted sell multiplier or lucrative buy order.
     */
    @JvmStatic
    @JvmOverloads
    public fun isLiquidableCommodityShulker(
        stack: ItemStack,
        senses: Senses,
        economy: Economy,
        minMultiplier: Double = DEFAULT_SURGE_MULTIPLIER,
        minOrderBonus: Double = DEFAULT_ORDER_BONUS,
    ): Boolean {
        if (!ShulkerPacker.isFilledShulkerBox(stack)) return false
        val contents = stack.containerItems
        if (contents.isEmpty()) return false
        if (contents.any { Stash.isValuable(it, senses) || ShulkerPacker.isShulkerBox(it) }) return false
        return contents.any { entry ->
            isCommodityItem(entry) && isSurgeOrOrderValuable(entry, economy, minMultiplier, minOrderBonus)
        }
    }

    /**
     * Whether [player] carries a filled commodity shulker box worth unpacking into inventory right now under [economy].
     */
    @JvmStatic
    @JvmOverloads
    public fun hasLiquidableCommodityShulker(
        player: Player,
        senses: Senses,
        economy: Economy,
        minMultiplier: Double = DEFAULT_SURGE_MULTIPLIER,
        minOrderBonus: Double = DEFAULT_ORDER_BONUS,
    ): Boolean {
        val inv = player.inventory
        if (freeSlots(inv) < 2) return false
        return findLiquidableShulkerSlot(inv, senses, economy, minMultiplier, minOrderBonus) >= 0
    }

    /**
     * Places a carried filled commodity shulker box, pulls sellable surge/order items into inventory until empty or
     * space runs low, and mines and recovers the shulker box cleanly back into inventory.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun unpackCommodityShulker(
        agent: Agent,
        senses: Senses,
        economy: Economy,
        minMultiplier: Double = DEFAULT_SURGE_MULTIPLIER,
        minOrderBonus: Double = DEFAULT_ORDER_BONUS,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): ShulkerUnpackResult {
        if (abort.asBoolean || senses.isCombatTagged) return ShulkerUnpackResult()
        val inv = agent.body.player.inventory
        if (freeSlots(inv) < 2) return ShulkerUnpackResult()
        val shulkerSlot = findLiquidableShulkerSlot(inv, senses, economy, minMultiplier, minOrderBonus)
        if (shulkerSlot < 0) return ShulkerUnpackResult()
        val spot = findAdjacentSolidSpot(agent, senses) ?: return ShulkerUnpackResult()
        val totalShulkersBefore = countAllShulkers(inv)
        if (!agent.placeBlock(shulkerSlot, spot)) return ShulkerUnpackResult()
        val unpacked = pullMatchingFromPlacedShulker(agent, senses, spot, abort) { stack ->
            isCommodityItem(stack) && isSurgeOrOrderValuable(stack, economy, minMultiplier, minOrderBonus)
        }
        val recovered = recoverPlacedShulker(agent, spot, totalShulkersBefore, abort)
        return ShulkerUnpackResult(
            shulkersUnpacked = if (unpacked > 0) 1 else 0,
            itemsUnpacked = unpacked,
            shulkersRecovered = if (recovered) 1 else 0,
        )
    }

    /**
     * Whether [stack] is a filled PvP kit shulker box containing at least one item satisfying [deficits].
     */
    @JvmStatic
    public fun matchesKitDeficits(
        stack: ItemStack,
        deficits: List<KitDeficit>,
        kitOptions: KitRenewalOptions,
    ): Boolean {
        if (!ShulkerPacker.isFilledShulkerBox(stack) || deficits.isEmpty()) return false
        val minDur = kitOptions.thresholds.minArmorDurabilityRatio
        val matches = deficits.map { kitItemMatch(it.kind, minDur) }
        return stack.containerItems.any { inside -> matches.any { it.matches(inside) } }
    }

    /**
     * Unpacks carried PvP kit shulker boxes to satisfy remaining [KitRenewal.assess] deficits, re-equips healthy
     * armor, and mines + picks up every shulker box back into inventory.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun unpackKitShulkers(
        agent: Agent,
        senses: Senses,
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): ShulkerUnpackResult {
        if (abort.asBoolean || senses.isCombatTagged) return ShulkerUnpackResult()
        val inv = agent.body.player.inventory
        var unpackedShulkers = 0
        var itemsPulled = 0
        var recoveredCount = 0
        val visitedSlots = HashSet<Int>()
        while (!abort.asBoolean && !senses.isCombatTagged) {
            val target = nextKitShulkerPlacement(agent, senses, kitOptions, visitedSlots) ?: break
            visitedSlots += target.first
            val totalBefore = countAllShulkers(inv)
            if (!agent.placeBlock(target.first, target.second)) break
            val pulled = pullKitDeficitsFromShulker(agent, senses, target.second, kitOptions, abort)
            val recovered = recoverPlacedShulker(agent, target.second, totalBefore, abort)
            if (pulled > 0) {
                unpackedShulkers++
                itemsPulled += pulled
                KitRenewal.equipReplacementArmor(agent, kitOptions)
            }
            if (recovered) recoveredCount++
        }
        return ShulkerUnpackResult(unpackedShulkers, itemsPulled, recoveredCount)
    }

    private fun nextKitShulkerPlacement(
        agent: Agent,
        senses: Senses,
        kitOptions: KitRenewalOptions,
        visitedSlots: Set<Int>,
    ): Pair<Int, BlockPos>? {
        val inv = agent.body.player.inventory
        val readiness = KitRenewal.assess(agent.body.player, kitOptions)
        if (readiness.isCombatReady || freeSlots(inv) < 1) return null
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { idx ->
            idx !in visitedSlots && matchesKitDeficits(inv.getItem(idx), readiness.deficits, kitOptions)
        } ?: return null
        val spot = findAdjacentSolidSpot(agent, senses) ?: return null
        return slot to spot
    }

    /**
     * Pulls one filled PvP kit shulker box matching remaining [KitRenewal.assess] deficits out of an already-open
     * storage container [menu] (`/ec` or vault chest); returns true when a kit shulker box was moved to inventory.
     */
    internal suspend fun pullMatchingKitShulkerFromMenu(
        agent: Agent,
        menu: ContainerMenu,
        kitOptions: KitRenewalOptions,
        abort: BooleanSupplier,
    ): Boolean {
        if (abort.asBoolean || agent.body.containerMenu !== menu) return false
        if (freeSlots(agent.body.player.inventory) <= 0) return false
        val readiness = KitRenewal.assess(agent.body.player, kitOptions)
        if (readiness.isCombatReady) return false
        val shulkerSlot = menu.slots.firstOrNull { slot ->
            !slot.isPlayerInventory && matchesKitDeficits(slot.item, readiness.deficits, kitOptions)
        } ?: return false
        val before = countAllShulkers(agent.body.player.inventory)
        agent.body.clickContainer(shulkerSlot.index, 0, ContainerInput.QUICK_MOVE)
        waitTicks(1)
        return countAllShulkers(agent.body.player.inventory) > before
    }

    private suspend fun pullMatchingFromPlacedShulker(
        agent: Agent,
        senses: Senses,
        spot: BlockPos,
        abort: BooleanSupplier,
        predicate: (ItemStack) -> Boolean,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(spot) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var unpacked = 0
        try {
            val targets = menu.slots.filter { !it.isPlayerInventory && !it.item.isEmpty && predicate(it.item) }
            for (slot in targets) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                if (freeSlots(agent.body.player.inventory) <= 1) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
                unpacked += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return unpacked
    }

    private suspend fun pullKitDeficitsFromShulker(
        agent: Agent,
        senses: Senses,
        spot: BlockPos,
        kitOptions: KitRenewalOptions,
        abort: BooleanSupplier,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(spot) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        val minDur = kitOptions.thresholds.minArmorDurabilityRatio
        var total = 0
        try {
            val deficits = KitRenewal.assess(agent.body.player, kitOptions).deficits
            for (deficit in deficits) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                total += pullSingleKitDeficit(agent, menu, deficit, minDur, abort)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return total
    }

    private suspend fun pullSingleKitDeficit(
        agent: Agent,
        menu: ContainerMenu,
        deficit: KitDeficit,
        minDur: Double,
        abort: BooleanSupplier,
    ): Int {
        val match = kitItemMatch(deficit.kind, minDur)
        val slots = menu.slots
            .filter { !it.isPlayerInventory && match.matches(it.item) }
            .sortedByDescending { GearScore.armorScore(it.item) }
        var left = deficit.missing
        var pulled = 0
        for (slot in slots) {
            val stop = left <= 0 || abort.asBoolean || agent.body.containerMenu !== menu ||
                freeSlots(agent.body.player.inventory) <= 1
            if (stop) break
            val before = slot.item.count
            agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
            waitTicks(1)
            val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
            val moved = (before - after).coerceAtLeast(0)
            pulled += moved
            left -= moved
        }
        return pulled
    }

    private suspend fun recoverPlacedShulker(
        agent: Agent,
        spot: BlockPos,
        totalShulkersBefore: Int,
        abort: BooleanSupplier,
    ): Boolean {
        val inv = agent.body.player.inventory
        agent.dig(spot, forDrops = false)
        if (countAllShulkers(inv) < totalShulkersBefore && !abort.asBoolean) {
            agent.goTo(Vec3.atBottomCenterOf(spot), 0.6)
            tickConditional(PICKUP_WAIT_TICKS) {
                abort.asBoolean || countAllShulkers(inv) >= totalShulkersBefore
            }
        }
        return countAllShulkers(inv) >= totalShulkersBefore
    }

    private fun findLiquidableShulkerSlot(
        inv: Inventory,
        senses: Senses,
        economy: Economy,
        minMultiplier: Double,
        minOrderBonus: Double,
    ): Int = (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
        isLiquidableCommodityShulker(inv.getItem(slot), senses, economy, minMultiplier, minOrderBonus)
    } ?: -1

    private fun isCommodityItem(stack: ItemStack): Boolean =
        !stack.isEmpty && (stack.item in COMMODITIES || stack.item in FarmGrinder.GRINDER_DROPS)

    private fun isSurgeOrOrderValuable(
        stack: ItemStack,
        economy: Economy,
        minMultiplier: Double,
        minOrderBonus: Double,
    ): Boolean {
        val quote = economy.sellQuotes.firstOrNull { it.item == stack.item }
        if (quote != null && economy.sellMultiplier(quote.category) >= minMultiplier) return true
        val direct = Trading.directUnitPrice(economy, stack.item)
        val order = Trading.bestOrderFor(economy, stack.item, stack.count)
        if (order != null && order.unitPrice > 0.0) {
            if (direct <= 0.0 || order.unitPrice >= direct * minOrderBonus) return true
        }
        return false
    }

    private fun countAllShulkers(inv: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).count { ShulkerPacker.isShulkerBox(inv.getItem(it)) }

    private fun freeSlots(inv: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).count { inv.getItem(it).isEmpty }

    private fun findAdjacentSolidSpot(agent: Agent, senses: Senses): BlockPos? {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        for (dir in Direction.Plane.HORIZONTAL) {
            val spot = feet.relative(dir)
            val below = spot.below()
            if (senses.canModify(spot) &&
                level.getBlockState(spot).canBeReplaced() &&
                level.getBlockState(spot.above()).canBeReplaced() &&
                level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
            ) {
                return spot
            }
        }
        return null
    }
}
