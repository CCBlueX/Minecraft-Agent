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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.KitRenewal
import net.ccbluex.agent.skills.games.smp.KitRenewalOptions
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpFarm
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.entity.SmokerBlockEntity
import net.minecraft.world.phys.Vec3
import java.util.function.Consumer
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot

/**
 * Round 5 live 26.4.1 client game-test verifications: drop-in [LevelSenses] world + text ingestion, live [SmpSnapshot]
 * save and fresh-session restore, live hopper-chest auto-smelter servicing + chest kit renewal, and live EWMA/median
 * snipe vs spoofed outlier rejection on a real container menu.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound5ResilienceAndSustainment(agent: TestAgent) {
    verifyLiveLevelSensesAndSnapshot(agent)
    verifyLiveHopperSmelterAndKitRenewal(agent)
    verifyLiveFairValueSnipeVsSpoofMenu(agent)
}

private fun GameTestScope.verifyLiveLevelSensesAndSnapshot(agent: TestAgent) {
    run("clear $playerName")
    run("kill @e[type=minecraft:end_crystal]")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:dirt")
    setBlock(BlockPos(2, -60, 0), "minecraft:chest")
    setBlock(BlockPos(2, -59, 0), "minecraft:hopper[facing=down]")
    setBlock(BlockPos(2, -58, 0), "minecraft:smoker")
    setBlock(BlockPos(-2, -60, 0), "minecraft:ender_chest")
    setBlock(BlockPos(0, -60, 3), "minecraft:respawn_anchor[charges=2]")
    setBlock(BlockPos(3, -60, 2), "minecraft:bamboo")
    run("summon minecraft:end_crystal -3.5 -60.0 2.5")
    awaitServer("block 2 -58 0 minecraft:smoker")
    awaitServer("block 0 -60 3 minecraft:respawn_anchor[charges=2]")
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    try {
        val commandsSent = ArrayList<String>()
        val profile = LevelSenses.Profile(
            ownName = playerName,
            commands = Commands(utility = UtilityCommands(denyTeleport = "/tpdeny")),
            party = PartyOptions(trustedTeammates = setOf("LiveAlly")),
            spawnRadius = 8.0,
            spawnCenter = AgentVec3(60.0, -60.0, 60.0),
        )
        val levelSenses = context.fromClient {
            val senses = LevelSenses(agent.agent.body.level, profile, Consumer(commandsSent::add))
            senses.tick()
            senses
        }
        val scan = levelSenses.worldScan
        check(AgentBlockPos(2, -60, 0) in scan.blocks.chests) { "LevelSenses missed chest: ${scan.blocks}" }
        check(AgentBlockPos(2, -58, 0) in scan.blocks.furnaces) { "LevelSenses missed smoker: ${scan.blocks}" }
        check(AgentBlockPos(2, -59, 0) in scan.blocks.hoppers) { "LevelSenses missed hopper: ${scan.blocks}" }
        check(AgentBlockPos(-2, -60, 0) in scan.blocks.enderChests) { "LevelSenses missed ender chest" }
        check(AgentBlockPos(0, -60, 3) in scan.blocks.chargedAnchors) { "LevelSenses missed charged anchor" }
        check(AgentBlockPos(3, -60, 2) in scan.blocks.crops) { "LevelSenses missed bamboo crop" }
        check(scan.entities.crystals.isNotEmpty()) { "LevelSenses missed live EndCrystal" }

        verifyLiveTextAndSnapshot(agent, levelSenses, commandsSent)
    } finally {
        run("kill @e[type=minecraft:end_crystal]")
        fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    }
}

private fun GameTestScope.verifyLiveTextAndSnapshot(
    agent: TestAgent,
    levelSenses: LevelSenses,
    commandsSent: List<String>,
) {
    levelSenses.onScoreboard(
        listOf("§6SMP", "§eBalance: §a$9.5K", "§bCrops Multiplier: §a2.0x", "§cHearts: §f12"),
    )
    levelSenses.onActionBar("§cCombat Timer: 8s")
    levelSenses.onChat("§cStrangerTrap has requested that you teleport to them.")
    check(levelSenses.economy?.balance == 9_500.0) { "Balance parse failed: ${levelSenses.economy?.balance}" }
    check(levelSenses.economy?.sellMultiplier("crops") == 2.0) { "Multiplier parse failed" }
    check(levelSenses.hearts == 12) { "Hearts parse failed: ${levelSenses.hearts}" }
    check(levelSenses.combatTagTicks == 160) { "Combat tag parse failed: ${levelSenses.combatTagTicks}" }
    check(levelSenses.pendingTeleportRequest != null) { "TPA parse failed" }

    val stashPos = AgentBlockPos(2, -60, 0)
    val homePos = AgentBlockPos(0, -60, 0)
    context.onClient {
        val smp1 = levelSenses.createGameMode(
            restock = RestockOptions(enabled = false),
            initialStash = StashState(home = homePos, chest = stashPos, isSealed = false),
        )
        smp1.tick(agent.agent)
        val saved = smp1.snapshot()
        check(saved.stash.stash.home == homePos) { "Snapshot lost home: $saved" }
        check(saved.stash.stash.chest == stashPos) { "Snapshot lost chest: $saved" }
        check(saved.market.liveBalance == 9_500.0) { "Snapshot lost balance: $saved" }
        check("LiveAlly" in saved.party.trustedTeammates) { "Snapshot lost party roster: $saved" }
        smp1.stop(agent.agent)

        val smp2 = levelSenses.createGameMode(restock = RestockOptions(enabled = false))
        smp2.restore(saved)
        smp2.tick(agent.agent)
        check(smp2.stash.home == homePos) { "Restored session lost home: ${smp2.stash}" }
        check(smp2.stash.chest == stashPos) { "Restored session lost chest: ${smp2.stash}" }
        check("LiveAlly" in smp2.snapshot().party.trustedTeammates) { "Restored session lost party roster" }
        smp2.stop(agent.agent)
    }
    check("/tpdeny" in commandsSent) { "Expected LevelSenses Smp to deny untrusted TPA: $commandsSent" }
}

private fun GameTestScope.verifyLiveHopperSmelterAndKitRenewal(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val collectionPos = BlockPos(2, -60, 0)
    val hopperPos = BlockPos(2, -59, 0)
    val smokerPos = BlockPos(2, -58, 0)
    val vaultPos = BlockPos(-2, -60, 0)
    setBlock(collectionPos, "minecraft:chest")
    setBlock(hopperPos, "minecraft:hopper[facing=down]")
    setBlock(smokerPos, "minecraft:smoker")
    setBlock(vaultPos, "minecraft:chest")
    awaitServer("block 2 -58 0 minecraft:smoker")
    awaitServer("block -2 -60 0 minecraft:chest")

    populateHopperSmelterAndVault(collectionPos, smokerPos, vaultPos)
    give("minecraft:coal", 8)
    equipDamagedPartialKit()
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val smelterResult = agent.run(context, 800, "Failed live hopper-smelter servicing") {
        val chests = SmpFarm.findHopperCollectionChests(body.level, AgentBlockPos(0, -60, 0), 6.0)
        check(AgentBlockPos(2, -60, 0) in chests) { "Did not detect hopper-fed collection chest: $chests" }
        SmpFarm.serviceSmelters(this, AgentBlockPos(0, -60, 0), range = 6.0, minFuelItems = 4)
    }
    check(smelterResult.itemsCollected >= 16) { "Expected >= 16 collected smelter items, got $smelterResult" }
    check(smelterResult.fuelLoaded >= 4) { "Expected >= 4 coal loaded into smoker, got $smelterResult" }
    check(carried(Items.DRIED_KELP) >= 16) {
        "Expected >= 16 dried kelp in inventory, got ${carried(Items.DRIED_KELP)}"
    }
    val smokerFuel = readSmokerFuelCount(smokerPos)
    check(smokerFuel >= 1) { "Expected live smoker fuel loaded, got $smokerFuel" }
    verifyLiveVaultKitRenewal(agent)
}

private fun GameTestScope.verifyLiveVaultKitRenewal(agent: TestAgent) {
    run("clear $playerName")
    equipDamagedPartialKit()
    ticks(4)
    val kitOpts = KitRenewalOptions(enabled = true)
    val renewalSenses = liveRound5Senses()
    val outcome = agent.run(context, 900, "Failed live chest kit renewal") {
        val before = KitRenewal.assess(body.player, kitOpts)
        check(!before.isCombatReady) { "Expected damaged partial kit to be unready" }
        KitRenewal.renewKit(
            agent = this,
            senses = renewalSenses,
            options = Options(),
            kitOptions = kitOpts,
            stashChests = listOf(AgentBlockPos(-2, -60, 0)),
        )
    }
    check(outcome.fromStorage >= 40) { "Expected >= 40 kit items pulled from vault chest, got $outcome" }
    check(outcome.readiness.isCombatReady) { "Expected full combat readiness after renewal: ${outcome.readiness}" }
    val headOk = context.fromClient {
        val head = agent.agent.body.player.getItemBySlot(EquipmentSlot.HEAD)
        KitRenewal.durabilityRatio(head) >= 0.99
    }
    val feetOk = context.fromClient {
        agent.agent.body.player.getItemBySlot(EquipmentSlot.FEET).`is`(AgentItems.DIAMOND_BOOTS)
    }
    check(headOk) { "Expected damaged helmet replaced with healthy vault helmet" }
    check(feetOk) { "Expected missing boots equipped from vault chest" }
}

private fun GameTestScope.verifyLiveFairValueSnipeVsSpoofMenu(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val menuPos = BlockPos(2, -60, 0)
    setBlock(menuPos, "minecraft:chest")
    awaitServer("block 2 -60 0 minecraft:chest")
    populateAdversarialAhChest(menuPos)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    agent.run(context, 600, "Failed live EWMA snipe vs spoof rejection on real menu") {
        val opened = useBlock(AgentBlockPos(2, -60, 0)) { body.containerMenu != null }
        check(opened) { "Could not open adversarial /ah chest" }
        waitTicks(4)
        val menu = checkNotNull(body.containerMenu) { "Menu closed before scan" }
        val listings = MenuScanner.readListings(menu, ListingSource.AUCTION)
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3, minSnipeMargin = 0.20))
        val econ = object : Economy {
            override val balance: Double = 10_000.0
            override val listings: List<Listing> = listings
        }
        val snipes = tracker.bestSnipes(econ, reserveBalance = 500.0, taxRate = 0.05, undercutRatio = 0.05)
        val diamondEst = checkNotNull(tracker.estimate(AgentItems.DIAMOND)) { "Missing diamond fair value" }
        check(diamondEst.isConfident && diamondEst.fairValue in 380.0..420.0) {
            "Fair value distorted by spoof spikes: $diamondEst"
        }
        check(tracker.isSpoofSpike(AgentItems.DIAMOND, 4_500.0)) { "Spoof spike not flagged" }
        val emeraldEst = checkNotNull(tracker.estimate(AgentItems.EMERALD)) { "Missing emerald estimate" }
        check(!emeraldEst.isConfident) { "Single-seller wash trap must not gain confidence: $emeraldEst" }
        check(snipes.size == 1 && snipes.single().listing.price == 600.0) {
            "Expected only the $600 snipe, got $snipes"
        }
        val target = snipes.single().listing
        val button = MenuButton.ByListing(
            item = ItemMatch.of(target.stack.item),
            maxPrice = target.price,
            seller = target.seller,
            minCount = target.stack.count,
        )
        val matched = menu.slots.filter { button.matches(it) }
        check(matched.size == 1 && matched.single().index == 5) {
            "ByListing must match only snipe slot 5, matched=${matched.map { it.index }}"
        }
        body.clickContainer(matched.single().index, 0, ContainerInput.QUICK_MOVE)
        waitTicks(2)
        body.closeContainer()
        waitTicks(4)
    }
    check(carried(Items.DIAMOND) == 4) { "Expected 4 sniped diamonds, got ${carried(Items.DIAMOND)}" }
    check(carried(Items.EMERALD) == 0) { "Expected 0 wash-trap emeralds bought" }
}

private fun GameTestScope.populateHopperSmelterAndVault(
    collectionPos: BlockPos,
    smokerPos: BlockPos,
    vaultPos: BlockPos,
) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val level = server.overworld()
        val collection = checkNotNull(level.getBlockEntity(collectionPos) as? ChestBlockEntity)
        collection.setItem(0, ItemStack(Items.DRIED_KELP, 16))
        collection.setChanged()

        val smoker = checkNotNull(level.getBlockEntity(smokerPos) as? SmokerBlockEntity)
        smoker.setItem(0, ItemStack(Items.KELP, 4))
        smoker.setItem(1, ItemStack.EMPTY)
        smoker.setItem(2, ItemStack(Items.DRIED_KELP, 4))
        smoker.setChanged()

        val vault = checkNotNull(level.getBlockEntity(vaultPos) as? ChestBlockEntity)
        vault.setItem(0, ItemStack(Items.DIAMOND_HELMET, 1))
        vault.setItem(1, ItemStack(Items.DIAMOND_BOOTS, 1))
        vault.setItem(2, ItemStack(Items.TOTEM_OF_UNDYING, 1))
        vault.setItem(3, ItemStack(Items.TOTEM_OF_UNDYING, 1))
        vault.setItem(4, ItemStack(Items.GOLDEN_APPLE, 4))
        vault.setItem(5, ItemStack(Items.ENDER_PEARL, 4))
        vault.setItem(6, ItemStack(Items.FIREWORK_ROCKET, 8))
        vault.setItem(7, ItemStack(Items.OBSIDIAN, 8))
        vault.setItem(8, ItemStack(Items.BREAD, 16))
        vault.setChanged()
    }
    await(context, 100, "Failed to populate hopper smelter and vault chest") { task.isDone }
    task.get()
}

private fun GameTestScope.equipDamagedPartialKit() {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val player = checkNotNull(server.playerList.getPlayerByName(playerName))
        val damagedHelmet = ItemStack(Items.DIAMOND_HELMET).apply { damageValue = (maxDamage * 0.92).toInt() }
        player.setItemSlot(McEquipmentSlot.HEAD, damagedHelmet)
        player.setItemSlot(McEquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE))
        player.setItemSlot(McEquipmentSlot.LEGS, ItemStack(Items.DIAMOND_LEGGINGS))
        player.setItemSlot(McEquipmentSlot.FEET, ItemStack.EMPTY)
        player.inventoryMenu.broadcastChanges()
    }
    await(context, 100, "Failed to equip damaged kit") { task.isDone }
    task.get()
}

private fun GameTestScope.readSmokerFuelCount(smokerPos: BlockPos): Int {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit<Int> {
        val smoker = checkNotNull(server.overworld().getBlockEntity(smokerPos) as? SmokerBlockEntity)
        smoker.getItem(1).count
    }
    await(context, 100, "Failed to read smoker fuel") { task.isDone }
    return task.get()
}

private fun GameTestScope.populateAdversarialAhChest(chestPos: BlockPos) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val chest = checkNotNull(server.overworld().getBlockEntity(chestPos) as? ChestBlockEntity)
        chest.setItem(0, ahStack(ItemStack(Items.DIAMOND, 1), "§cSpoof Diamond", "$4,500", "ScammerA"))
        chest.setItem(1, ahStack(ItemStack(Items.DIAMOND, 1), "§cBait Diamond", "$950", "ScammerA"))
        chest.setItem(2, ahStack(ItemStack(Items.DIAMOND, 1), "§bFair A", "$400", "TraderA"))
        chest.setItem(3, ahStack(ItemStack(Items.DIAMOND, 1), "§bFair B", "$410", "TraderB"))
        chest.setItem(4, ahStack(ItemStack(Items.DIAMOND, 1), "§bFair C", "$390", "TraderC"))
        chest.setItem(5, ahStack(ItemStack(Items.DIAMOND, 4), "§aSnipe Deal", "$600", "Mispricer"))
        chest.setItem(6, ahStack(ItemStack(Items.EMERALD, 1), "§cWash Trap", "$8,000", "WashBot"))
        chest.setItem(7, ahStack(ItemStack(Items.EMERALD, 1), "§cWash Bait", "$2,200", "WashBot"))
        chest.setChanged()
    }
    await(context, 100, "Failed to populate adversarial /ah chest") { task.isDone }
    task.get()
    awaitServer("items block ${chestPos.x} ${chestPos.y} ${chestPos.z} container.5 minecraft:diamond")
}

private fun ahStack(stack: ItemStack, name: String, price: String, seller: String): ItemStack =
    stack.apply {
        set(DataComponents.CUSTOM_NAME, Component.literal(name))
        set(
            DataComponents.LORE,
            ItemLore(listOf(Component.literal("§aPrice: §f$price"), Component.literal("§7Seller: §e$seller"))),
        )
    }

private fun liveRound5Senses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(50.0, -60.0, 50.0)
    override fun sendCommand(command: String) = Unit
}
