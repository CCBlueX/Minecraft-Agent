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

import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item

private const val GRINDER_RETRY_TICKS = 30L
private const val SHULKER_UNPACK_RETRY_TICKS = 40L
private const val SHULKER_PACK_HOLD_TICKS = 200L
private const val BREW_RETRY_TICKS = 60L
private const val GRINDER_SAFE_HEALTH = 10f

/**
 * Per-session retry timers and counters for Round 10 villager trading, anvil upgrading and brewing supplies.
 *
 * @agent gemini-4-neon
 */
internal class UpgradeStats {
    var villagerRetryAt: Long = 0L
    var anvilRetryAt: Long = 0L
    var villagerTrades: Int = 0
    var booksAcquired: Int = 0
    var anvilUpgrades: Int = 0
    var bottlesFilled: Int = 0
}

/**
 * Whether a carried commodity shulker box should be unpacked for boosted `/sell`, `/orders` or `/ah` liquidation.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsShulkerLiquidation(): Boolean {
    if (ticks < shulkerUnpackRetryAt || ticks < tradeRetryAt || isEffectivelyCombatTagged) return false
    val recentlyPacked = ticks - lastShulkerPackedAt < SHULKER_PACK_HOLD_TICKS &&
        marketCache.multiplierShifts == lastPackedMultiplierShifts
    if (recentlyPacked) return false
    val market = senses.commands.market
    if (market.sell == null && market.orders == null && senses.commands.sellAuction(1L) == null) return false
    val economy = effectiveEconomy() ?: return false
    return ShulkerLogistics.hasLiquidableCommodityShulker(agent.body.player, liveSenses(), economy)
}

/**
 * Unpacks one carried surge/order commodity shulker box into inventory and recovers the emptied shulker box cleanly.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.unpackCommodityShulkerForSale() {
    val economy = effectiveEconomy() ?: return
    val result = ShulkerLogistics.unpackCommodityShulker(
        agent = agent,
        senses = liveSenses(),
        economy = economy,
        abort = abortCheck(),
    )
    if (result.didWork) {
        bulkShulkersUnpacked += result.shulkersUnpacked
    } else {
        shulkerUnpackRetryAt = ticks + SHULKER_UNPACK_RETRY_TICKS
    }
}

/**
 * Whether an autonomous combat potion brewing batch can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsBrewingNow(): Boolean {
    if (!brewOptions.enabled || ticks < brewRetryAt || isEffectivelyCombatTagged) return false
    return SmpBrewing.canBrew(agent.body.player, agent.body.level, activeHomeCenter(), brewOptions)
}

/**
 * Runs one autonomous brewing-stand batch for missing Fire Resistance, Strength or Speed potions.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.brewCombatPotions() {
    val result = SmpBrewing.brewNextBatch(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        options = brewOptions,
        abort = abortCheck(),
    )
    upgrades.bottlesFilled += result.bottlesFilled
    if (result.didBrew) {
        potionsBrewed += result.potionsBrewed
        checkpointNow()
    } else {
        brewRetryAt = ticks + BREW_RETRY_TICKS
    }
}

/**
 * Whether an autonomous villager trading-hall pass can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsVillagerHallNow(): Boolean {
    if (!villagerOptions.enabled || ticks < upgrades.villagerRetryAt || isEffectivelyCombatTagged) return false
    return VillagerHall.canTrade(agent.body.player, agent.body.level, activeHomeCenter(), villagerOptions)
}

/**
 * Executes one villager trading-hall pass converting farmed goods into emeralds and discounted books/gear.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.tradeAtVillagerHall() {
    val result = VillagerHall.tradeWithHall(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        economy = effectiveEconomy(),
        options = villagerOptions,
        abort = abortCheck(),
    )
    upgrades.villagerTrades += result.tradesExecuted
    upgrades.booksAcquired += result.booksBought
    if (result.didTrade) {
        checkpointNow()
    } else {
        upgrades.villagerRetryAt = ticks + villagerOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether an autonomous anvil book-enchant or gear-repair pass can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsAnvilUpgradeNow(): Boolean {
    if (!anvilOptions.enabled || ticks < upgrades.anvilRetryAt || isEffectivelyCombatTagged) return false
    return AnvilUpgrade.canUpgrade(agent.body.player, agent.body.level, activeHomeCenter(), anvilOptions)
}

/**
 * Applies a carried enchanted book or repairs damaged gear at a nearby anvil.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runAnvilUpgrade() {
    val result = AnvilUpgrade.upgradeAtAnvil(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        options = anvilOptions,
        abort = abortCheck(),
    )
    if (result.didUpgrade) {
        upgrades.anvilUpgrades += result.booksApplied + result.itemsRepaired
        checkpointNow()
    } else {
        upgrades.anvilRetryAt = ticks + anvilOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Dynamic `$/min` farm-source ranking, spawner/mob-grinder sweep loops and bulk shulker packing routines for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.hasGrinderWorkNow(): Boolean {
    if (ticks < grinderRetryAt || freeInventorySlots() <= 1) return false
    return FarmGrinder.hasGrinderWork(agent.body.level, activeHomeCenter(), options.farm.range)
}

/**
 * Whether nearby enemies are solely non-creeper grinder mobs clustered near a home spawner while the player is
 * healthy and armed, allowing [FarmGrinder] to sweep them with a Looting weapon cleanly.
 *
 * @agent gemini-4-neon
 */
internal fun Session.shouldPreferGrinderSweep(): Boolean {
    val player = agent.body.player
    if (player.health < GRINDER_SAFE_HEALTH) return false
    if (FarmGrinder.bestLootingWeaponSlot(player.inventory) < 0) return false
    if (FarmGrinder.findNearbySpawners(agent.body.level, activeHomeCenter(), options.farm.range).isEmpty()) {
        return false
    }
    val near = agent.body.level.getEntitiesOfClass(Enemy::class.java, player.boundingBox.inflate(10.0)) { it.isAlive }
    return near.isNotEmpty() && near.none { it is Creeper }
}

/**
 * Picks and launches the highest-paying currently available farm source (`CROP_FARM`, `SMELTER`, `SPAWNER_GRINDER`,
 * `DIMENSION_LOOP`) ranked dynamically by [Session.farmRanker]; returns false when none is available.
 *
 * @agent gemini-4-neon
 */
internal fun Session.launchBestRankedFarmTask(): Boolean {
    val available = ArrayList<FarmSourceKind>(4)
    if (hasDimensionResources()) available += FarmSourceKind.DIMENSION_LOOP
    if (hasGrinderWorkNow()) available += FarmSourceKind.SPAWNER_GRINDER
    if (hasRipeFarm()) available += FarmSourceKind.CROP_FARM
    if (needsSmelterService()) available += FarmSourceKind.SMELTER
    if (available.isEmpty()) return false
    val chosen = farmRanker.bestAvailable(available, effectiveEconomy()) ?: available.first()
    when (chosen) {
        FarmSourceKind.DIMENSION_LOOP -> launch("DimensionHarvest") { runRankedDimensionHarvest() }
        FarmSourceKind.SPAWNER_GRINDER -> launch("SpawnerGrinding") { runRankedGrinderSweep() }
        FarmSourceKind.CROP_FARM -> launch("Farming") { runRankedCropFarm() }
        FarmSourceKind.SMELTER -> launch("ServicingSmelter") { runRankedSmelterService() }
    }
    return true
}

internal suspend fun Session.runRankedGrinderSweep() {
    val startTicks = ticks
    val beforeValue = carriedCommodityValue()
    val result = FarmGrinder.sweepSpawnerGrinder(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        range = options.farm.range,
        packShulkers = options.stash.packShulkers,
        abort = abortCheck(),
    )
    spawnerMobsKilled += result.mobsKilled
    smelterItemsCollected += result.itemsCollected
    bulkShulkerItemsPacked += result.itemsPacked
    if (result.itemsPacked > 0) {
        itemsStashed += result.itemsPacked
        lastShulkerPackedAt = ticks
        lastPackedMultiplierShifts = marketCache.multiplierShifts
    }
    val elapsed = (ticks - startTicks).coerceAtLeast(1L)
    val gained = (carriedCommodityValue() - beforeValue).coerceAtLeast(0.0) + result.itemsPacked * 10.0
    if (result.didWork) {
        farmRanker.record(FarmSourceKind.SPAWNER_GRINDER, maxOf(gained, result.mobsKilled * 20.0), elapsed)
    } else {
        grinderRetryAt = ticks + GRINDER_RETRY_TICKS
    }
}

private suspend fun Session.runRankedCropFarm() {
    val startTicks = ticks
    val beforeValue = carriedCommodityValue()
    farmCrops()
    val elapsed = (ticks - startTicks).coerceAtLeast(1L)
    val gained = (carriedCommodityValue() - beforeValue).coerceAtLeast(0.0)
    farmRanker.record(FarmSourceKind.CROP_FARM, gained, elapsed)
}

private suspend fun Session.runRankedSmelterService() {
    val startTicks = ticks
    val beforeValue = carriedCommodityValue()
    serviceSmelterAndHoppers()
    val elapsed = (ticks - startTicks).coerceAtLeast(1L)
    val gained = (carriedCommodityValue() - beforeValue).coerceAtLeast(0.0)
    farmRanker.record(FarmSourceKind.SMELTER, gained, elapsed)
}

private suspend fun Session.runRankedDimensionHarvest() {
    val startTicks = ticks
    val beforeValue = carriedCommodityValue()
    harvestDimensionResources()
    val elapsed = (ticks - startTicks).coerceAtLeast(1L)
    val gained = (carriedCommodityValue() - beforeValue).coerceAtLeast(0.0)
    farmRanker.record(FarmSourceKind.DIMENSION_LOOP, gained, elapsed)
}

private fun Session.carriedCommodityValue(): Double {
    val economy = effectiveEconomy() ?: return 0.0
    val inv = agent.body.player.inventory
    var total = 0.0
    for (slot in 0 until Inventory.INVENTORY_SIZE) {
        val stack = inv.getItem(slot)
        if (stack.isEmpty) continue
        if (stack.item !in COMMODITIES && stack.item !in FarmGrinder.GRINDER_DROPS) continue
        total += bestUnitPrice(economy, stack.item) * stack.count
    }
    return total
}

private fun bestUnitPrice(economy: Economy, item: Item): Double {
    val direct = Trading.directUnitPrice(economy, item)
    val order = Trading.bestOrderFor(economy, item, 64)?.unitPrice ?: 0.0
    return maxOf(direct, order)
}
