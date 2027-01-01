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
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.PortalHazardKind
import net.ccbluex.agent.skills.games.smp.PortalSafety
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpFarm
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.market.ArbitrageChoice
import net.ccbluex.agent.skills.market.ArbitrageOptions
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ChainArbitrage
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.PartialOrderProgress
import net.ccbluex.agent.skills.market.TrackedAuction
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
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
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.Vec3
import java.io.File
import java.nio.file.Files
import java.util.function.Consumer
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems

/**
 * Round 6 live 26.4.1 client game-test verifications: atomic disk JSON [SmpSnapshotCodec] save/load with multi-dimension
 * vault isolation, live obsidian + lava trapped-portal detection and escape (pre-buff fire resistance, offhand totem,
 * chorus breakout), and live cross-item snipe -> smoke -> craft chain arbitrage on real 26.4.1 chunks.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound6MultiDimensionAndArbitrage(agent: TestAgent) {
    verifyLiveDiskSnapshotCodec(agent)
    verifyLiveTrappedPortalDetectionAndEscape(agent)
    verifyLiveCrossItemChainProcessing(agent)
}

private fun GameTestScope.verifyLiveDiskSnapshotCodec(agent: TestAgent) {
    val tempDir = Files.createTempDirectory("smp-r6-snapshot").toFile()
    try {
        val file = File(tempDir, "live-smp-snapshot.json")
        val owStash = StashState(
            home = AgentBlockPos(0, -60, 0),
            chest = AgentBlockPos(2, -60, 0),
            isSealed = true,
            stashedItems = 16,
            sealPos = AgentBlockPos(0, -58, 0),
            dimensionId = Level.OVERWORLD,
        )
        val netherStash = StashState(
            home = AgentBlockPos(32, 64, 32),
            chest = AgentBlockPos(33, 64, 32),
            isSealed = true,
            stashedItems = 8,
            sealPos = AgentBlockPos(32, 66, 32),
            dimensionId = Level.NETHER,
        )
        context.onClient {
            val profile = LevelSenses.Profile(
                ownName = playerName,
                party = PartyOptions(role = Role.TRADER, trustedTeammates = setOf("LiveDiskAlly")),
            )
            val senses = LevelSenses(agent.agent.body.level, profile, Consumer {})
            val smp1 = senses.createGameMode(restock = RestockOptions(enabled = false), initialStash = owStash)
            smp1.tick(agent.agent)
            val baseSnap = smp1.snapshot()
            val enriched = baseSnap.copy(
                stash = baseSnap.stash.copy(
                    dimensionStashes = baseSnap.stash.dimensionStashes + (Level.NETHER to netherStash),
                ),
                auctions = AuctionBookSnapshot(
                    activeListings = listOf(TrackedAuction("live-ah-1", AgentItems.DIAMOND, 4, 1_500.0, 20L)),
                    orders = listOf(PartialOrderProgress("live-ord-1", AgentItems.DRIED_KELP_BLOCK, 240.0, 192, 64)),
                ),
            )
            SmpSnapshotCodec.save(file, enriched)
            check(file.isFile) { "Snapshot file missing after save" }
            check(tempDir.listFiles()?.none { it.name.endsWith(".tmp") } == true) { "Leftover .tmp after atomic move" }
            val loaded = checkNotNull(SmpSnapshotCodec.load(file)) { "SmpSnapshotCodec.load returned null" }
            check(loaded == enriched) { "Loaded live snapshot did not match saved state" }
            smp1.stop(agent.agent)

            val smp2 = senses.createGameMode(restock = RestockOptions(enabled = false))
            smp2.restore(loaded)
            smp2.tick(agent.agent)
            check(smp2.stashIn(Level.OVERWORLD) == owStash) { "Lost Overworld vault after disk reload" }
            check(smp2.stashIn(Level.NETHER) == netherStash) { "Lost Nether vault after disk reload" }
            check(smp2.auctionMetrics.activeSlots == 1) { "Lost active /ah slot after disk reload" }
            check(smp2.auctionMetrics.partialOrdersActive == 1) { "Lost partial order after disk reload" }
            smp2.stop(agent.agent)
        }
    } finally {
        tempDir.deleteRecursively()
    }
}

private fun GameTestScope.verifyLiveTrappedPortalDetectionAndEscape(agent: TestAgent) {
    run("clear $playerName")
    run("effect clear $playerName")
    fill(BlockPos(-8, -60, -8), BlockPos(8, -55, 8), "minecraft:air")
    fill(BlockPos(-8, -61, -8), BlockPos(8, -61, 8), "minecraft:stone")
    buildLiveTrappedPortalCage()
    equipLivePortalEscapeKit()
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound6Senses()
    try {
        val escaped = agent.run(context, 700, "Failed live obsidian + lava trapped-portal escape") {
            val initial = checkNotNull(PortalSafety.detectPortalTrap(this, senses)) {
                "PortalSafety failed to detect live obsidian + lava portal trap"
            }
            check(PortalHazardKind.OBSIDIAN_CAGE in initial.hazards) {
                "Expected OBSIDIAN_CAGE hazard, got ${initial.hazards}"
            }
            check(PortalHazardKind.LAVA_TRAP in initial.hazards) {
                "Expected LAVA_TRAP hazard, got ${initial.hazards}"
            }
            PortalSafety.escape(agent = this, senses = senses, maxTicks = 260)
        }
        check(escaped) { "PortalSafety.escape returned false on live trapped portal" }
        val fireRes = context.fromClient { agent.agent.body.player.hasEffect(MobEffects.FIRE_RESISTANCE) }
        val totemOffhand = context.fromClient {
            agent.agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(AgentItems.TOTEM_OF_UNDYING)
        }
        val trapAfter = context.fromClient { PortalSafety.detectPortalTrap(agent.agent, senses) }
        check(fireRes) { "Expected player to have pre-buffed Fire Resistance" }
        check(totemOffhand) { "Expected offhand totem equipped during portal escape" }
        check(trapAfter == null) { "Expected player clear of trapped portal after escape, still saw $trapAfter" }
    } finally {
        run("effect clear $playerName")
        run("tp $playerName 0.5 -60 0.5")
        fill(BlockPos(-8, -60, -8), BlockPos(8, -55, 8), "minecraft:air")
        fill(BlockPos(-8, -61, -8), BlockPos(8, -61, 8), "minecraft:stone")
    }
}

private fun GameTestScope.verifyLiveCrossItemChainProcessing(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val marketChest = BlockPos(2, -60, 0)
    val smokerPos = BlockPos(-2, -60, 0)
    val craftPos = BlockPos(-2, -60, 2)
    setBlock(marketChest, "minecraft:chest")
    setBlock(smokerPos, "minecraft:smoker")
    setBlock(craftPos, "minecraft:crafting_table")
    awaitServer("block 2 -60 0 minecraft:chest")
    awaitServer("block -2 -60 0 minecraft:smoker")
    awaitServer("block -2 -60 2 minecraft:crafting_table")
    populateCrossItemArbitrageChest(marketChest)
    give("minecraft:coal", 4)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    agent.run(context, 1600, "Failed live cross-item snipe -> smoke -> craft chain processing") {
        val opened = useBlock(AgentBlockPos(2, -60, 0)) { body.containerMenu != null }
        check(opened) { "Could not open cross-item arbitrage market chest" }
        waitTicks(4)
        val menu = checkNotNull(body.containerMenu) { "Arbitrage chest closed before scan" }
        val scanned = MenuScanner.readListings(menu, ListingSource.AUCTION)
        val econ = object : Economy {
            override val balance: Double = 2_000.0
            override val listings: List<Listing> = scanned
            override val buyOrders: List<BuyOrder> = listOf(
                BuyOrder("live-cane-flip", AgentItems.SUGAR_CANE, unitPrice = 15.0, remaining = 16),
                BuyOrder("live-kelp-order", AgentItems.DRIED_KELP_BLOCK, unitPrice = 2_200.0, remaining = 4),
            )
        }
        val choice = checkNotNull(
            ChainArbitrage.bestOpportunity(econ, ArbitrageOptions(reserveBalance = 200.0)),
        ) { "ChainArbitrage returned no opportunity" }
        check(choice is ArbitrageChoice.ChainSpread && choice.plan.output == AgentItems.DRIED_KELP_BLOCK) {
            "Expected kelp -> dried_kelp -> dried_kelp_block ChainSpread, got $choice"
        }

        val bought = withdrawFromMenu(
            openCommand = Runnable {},
            items = ItemMatch.of(AgentItems.KELP),
            maxCount = 9,
        )
        check(bought is MenuOutcome.Succeeded && bought.itemsMoved == 9) {
            "Failed to pull 9 raw kelp from market chest: $bought"
        }
        waitTicks(2)
        val dried = SmpFarm.dryKelp(this, count = 9)
        check(dried == 9) { "Expected 9 dried kelp from live smoker, got $dried" }
        val recipe = checkNotNull(GridRecipes.of(AgentItems.DRIED_KELP_BLOCK).firstOrNull())
        val crafted = craft(recipe, times = 1)
        check(crafted == 1) { "Expected 1 dried_kelp_block crafted on live table, got $crafted" }
        waitTicks(4)
    }
    check(carried(Items.DRIED_KELP_BLOCK) == 1) {
        "Expected 1 finished dried_kelp_block in inventory, got ${carried(Items.DRIED_KELP_BLOCK)}"
    }
}

private fun GameTestScope.buildLiveTrappedPortalCage() {
    fill(BlockPos(-1, -61, 2), BlockPos(2, -57, 2), "minecraft:obsidian")
    fill(BlockPos(0, -60, 2), BlockPos(1, -58, 2), "minecraft:nether_portal[axis=x]")
    fill(BlockPos(-1, -60, -1), BlockPos(2, -58, -1), "minecraft:obsidian")
    fill(BlockPos(-1, -60, 3), BlockPos(2, -58, 3), "minecraft:obsidian")
    fill(BlockPos(-1, -60, 0), BlockPos(-1, -58, 2), "minecraft:obsidian")
    fill(BlockPos(2, -60, 0), BlockPos(2, -58, 2), "minecraft:obsidian")
    fill(BlockPos(0, -58, 0), BlockPos(1, -58, 1), "minecraft:obsidian")
    setBlock(BlockPos(1, -61, 1), "minecraft:lava")
    awaitServer("block 0 -60 2 minecraft:nether_portal")
    awaitServer("block 1 -61 1 minecraft:lava")
}

private fun GameTestScope.equipLivePortalEscapeKit() {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val player = checkNotNull(server.playerList.getPlayerByName(playerName))
        val fireRes = PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE)
        player.inventory.setItem(0, fireRes)
        player.inventory.setItem(1, ItemStack(Items.CHORUS_FRUIT, 4))
        player.inventory.setItem(9, ItemStack(Items.TOTEM_OF_UNDYING, 1))
        player.inventoryMenu.broadcastChanges()
    }
    await(context, 100, "Failed to equip live portal escape kit") { task.isDone }
    task.get()
}

private fun GameTestScope.populateCrossItemArbitrageChest(chestPos: BlockPos) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val chest = checkNotNull(server.overworld().getBlockEntity(chestPos) as? ChestBlockEntity)
        chest.setItem(0, round6AhStack(ItemStack(Items.SUGAR_CANE, 16), "§eDirect Cane", "$160", "CaneTrader"))
        chest.setItem(1, round6AhStack(ItemStack(Items.KELP, 9), "§aRaw Kelp Snipe", "$45", "KelpTrader"))
        chest.setChanged()
    }
    await(context, 100, "Failed to populate cross-item arbitrage chest") { task.isDone }
    task.get()
    awaitServer("items block ${chestPos.x} ${chestPos.y} ${chestPos.z} container.1 minecraft:kelp")
}

private fun round6AhStack(stack: ItemStack, name: String, price: String, seller: String): ItemStack =
    stack.apply {
        set(DataComponents.CUSTOM_NAME, Component.literal(name))
        set(
            DataComponents.LORE,
            ItemLore(listOf(Component.literal("§aPrice: §f$price"), Component.literal("§7Seller: §e$seller"))),
        )
    }

private fun liveRound6Senses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(50.0, -60.0, 50.0)
    override fun sendCommand(command: String) = Unit
}
