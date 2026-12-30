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

private const val BREW_RETRY_TICKS = 60L
private const val KIT_PACK_RETRY_TICKS = 80L

/**
 * Per-session retry timers, shulker catalog, restock backoff and counters for Round 10-11 progression loops.
 *
 * @agent gemini-4-neon
 */
internal class UpgradeStats {
    var villagerRetryAt: Long = 0L
    var anvilRetryAt: Long = 0L
    var smithingRetryAt: Long = 0L
    var enchantingRetryAt: Long = 0L
    var kitPackRetryAt: Long = 0L
    var grindstoneRetryAt: Long = 0L
    var netheriteCraftRetryAt: Long = 0L
    var lastSosAlertTick: Long = -1000L
    var villagerTrades: Int = 0
    var booksAcquired: Int = 0
    var anvilUpgrades: Int = 0
    var booksMerged: Int = 0
    var bottlesFilled: Int = 0
    var smithingUpgrades: Int = 0
    var tableEnchants: Int = 0
    var kitShulkersPacked: Int = 0
    var grindstoneDisenchants: Int = 0
    var netheriteIngotsCrafted: Int = 0
    var templatesDuplicated: Int = 0
    var stasisRescues: Int = 0
    val pendingStasisRescues = ArrayDeque<StasisChamber>()
    val activeSosAllies = HashMap<String, Long>()
    val villagerRestock = VillagerRestockTracker()
    val shulkerCatalog = ShulkerCatalog()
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
    return VillagerHall.canTrade(
        agent.body.player,
        agent.body.level,
        activeHomeCenter(),
        villagerOptions,
        ticks,
        upgrades.villagerRestock,
    )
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
        nowTicks = ticks,
        restockTracker = upgrades.villagerRestock,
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
 * Whether an autonomous anvil book-merge, book-enchant or gear-repair pass can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsAnvilUpgradeNow(): Boolean {
    if (!anvilOptions.enabled || ticks < upgrades.anvilRetryAt || isEffectivelyCombatTagged) return false
    return AnvilUpgrade.canUpgrade(agent.body.player, agent.body.level, activeHomeCenter(), anvilOptions)
}

/**
 * Applies or merges carried enchanted books or repairs damaged gear at a nearby anvil.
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
        upgrades.anvilUpgrades += result.booksApplied + result.itemsRepaired + result.booksMerged
        upgrades.booksMerged += result.booksMerged
        checkpointNow()
    } else {
        upgrades.anvilRetryAt = ticks + anvilOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether an autonomous Smithing Table diamond-to-Netherite upgrade can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsSmithingUpgradeNow(): Boolean {
    if (!smithingOptions.enabled || ticks < upgrades.smithingRetryAt || isEffectivelyCombatTagged) return false
    if (netheriteCraftOptions.enabled && netheriteCraftOptions.preserveLastTemplate &&
        agent.body.player.inventory.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE) <= 1
    ) {
        return false
    }
    return SmithingUpgrade.canUpgrade(agent.body.player, agent.body.level, activeHomeCenter(), smithingOptions)
}

/**
 * Upgrades worn diamond armor or carried diamond weapons/tools to Netherite at a nearby smithing table.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runSmithingUpgrade() {
    val result = SmithingUpgrade.upgradeAtSmithingTable(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        options = smithingOptions,
        abort = abortCheck(),
    )
    if (result.didUpgrade) {
        upgrades.smithingUpgrades += result.itemsUpgraded
        checkpointNow()
    } else {
        upgrades.smithingRetryAt = ticks + smithingOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether an autonomous Enchanting Table bootstrap pass can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsEnchantingNow(): Boolean {
    if (!enchantingOptions.enabled || ticks < upgrades.enchantingRetryAt || isEffectivelyCombatTagged) return false
    return EnchantingLoop.canEnchant(agent.body.player, agent.body.level, activeHomeCenter(), enchantingOptions)
}

/**
 * Enchants unenchanted armor or weapons with carried lapis lazuli and XP levels at a nearby enchanting table.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runEnchantingLoop() {
    val result = EnchantingLoop.enchantAtTable(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        options = enchantingOptions,
        abort = abortCheck(),
    )
    if (result.didEnchant) {
        upgrades.tableEnchants += result.itemsEnchanted
        checkpointNow()
    } else {
        upgrades.enchantingRetryAt = ticks + enchantingOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether surplus PvP kit gear and consumables should be packed into a carried empty shulker box for `/ec` backup.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsBackupKitPackNow(): Boolean {
    if (!kitRenewalOptions.enabled || !options.stash.packShulkers) return false
    if (ticks < upgrades.kitPackRetryAt || isEffectivelyCombatTagged) return false
    return KitShulkerPacker.canPackBackupKitShulker(agent.body.player, kitRenewalOptions)
}

/**
 * Packs surplus PvP kit gear and consumables into a backup shulker box, stores it in `/ec`, and updates the catalog.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.packBackupKitShulker() {
    val result = KitShulkerPacker.packAndStoreBackupKit(
        agent = agent,
        senses = liveSenses(),
        kitOptions = kitRenewalOptions,
        catalog = upgrades.shulkerCatalog,
        nowTicks = ticks,
        abort = abortCheck(),
    )
    if (result.didPack) {
        upgrades.kitShulkersPacked += result.shulkersPacked
        itemsStashed += result.itemsPacked
        checkpointNow()
    } else {
        upgrades.kitPackRetryAt = ticks + KIT_PACK_RETRY_TICKS
    }
}

/**
 * Whether a grindstone XP-recycling pass can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsGrindstoneNow(): Boolean {
    if (!grindstoneOptions.enabled || ticks < upgrades.grindstoneRetryAt || isEffectivelyCombatTagged) return false
    return GrindstoneLoop.canDisenchant(agent.body.player, agent.body.level, activeHomeCenter(), grindstoneOptions)
}

/**
 * Disenchants trash mob-grinder and low-tier enchanted gear at a nearby grindstone to recycle XP levels.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runGrindstoneLoop() {
    val result = GrindstoneLoop.disenchantTrash(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        options = grindstoneOptions,
        abort = abortCheck(),
    )
    if (result.didDisenchant) {
        upgrades.grindstoneDisenchants += result.itemsDisenchanted
        checkpointNow()
    } else {
        upgrades.grindstoneRetryAt = ticks + grindstoneOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether Netherite ingot crafting or upgrade template duplication can run right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsNetheriteCraftingNow(): Boolean {
    if (!netheriteCraftOptions.enabled || ticks < upgrades.netheriteCraftRetryAt || isEffectivelyCombatTagged) {
        return false
    }
    return NetheriteCrafting.canCraftSupplies(agent.body.player, agent.body.level, netheriteCraftOptions)
}

/**
 * Self-crafts Netherite ingots and duplicates Netherite upgrade templates (`1 -> 2`) without consuming the seed.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runNetheriteCrafting() {
    val result = NetheriteCrafting.craftNetheriteSupplies(agent, netheriteCraftOptions, abortCheck())
    if (result.didCraft) {
        upgrades.netheriteIngotsCrafted += result.ingotsCrafted
        upgrades.templatesDuplicated += result.templatesDuplicated
        suppliesCrafted += result.ingotsCrafted + result.templatesDuplicated
        checkpointNow()
    } else {
        upgrades.netheriteCraftRetryAt = ticks + netheriteCraftOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}

/**
 * Whether a queued teammate Ender-Pearl stasis-chamber rescue awaits triggering right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsStasisTriggerNow(): Boolean =
    stasisOptions.enabled && upgrades.pendingStasisRescues.isNotEmpty()

/**
 * Sprints to the queued teammate's stasis trapdoor and closes it so their floating pearl warps them home.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.runStasisTrigger() {
    val chamber = upgrades.pendingStasisRescues.removeFirstOrNull() ?: return
    val result = StasisRescue.triggerChamber(agent, chamber, abortCheck())
    if (result.triggered) {
        upgrades.stasisRescues++
        checkpointNow()
    }
}

/**
 * Broadcasts an SOS rescue callout in team chat when retreating under threat so a base watcher triggers stasis.
 *
 * @agent gemini-4-neon
 */
internal fun Session.maybeBroadcastSos(attackerName: String?) {
    if (!stasisOptions.enabled || partyOptions.trustedTeammates.isEmpty()) return
    if (ticks - upgrades.lastSosAlertTick < stasisOptions.sosCooldownTicks.coerceAtLeast(20L)) return
    val selfName = agent.body.player.scoreboardName
    if (StasisRescue.emitSosAlert(senses, selfName, agent.body.player.blockPosition(), attackerName)) {
        upgrades.lastSosAlertTick = ticks
        teamAlertsSent++
    }
}
