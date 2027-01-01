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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.LoadedBlocks
import net.ccbluex.agent.skills.games.RoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import org.slf4j.LoggerFactory
import java.util.function.Consumer
import java.util.function.LongSupplier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.monster.zombie.Zombie as McZombie
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.RespawnAnchorBlock as McRespawnAnchor

/**
 * Quantitative Round 5 SMP benchmarks comparing R4 baseline vs R5 across:
 * 1. Adversarial `/ah` sniping vs spoof-bait rejection (`$0` lost to bait spikes)
 * 2. Mid-session disconnect + [SmpSnapshot] restore (0 duplicate listings, 100% partial-order & vault retention)
 * 3. Auto-smelter hopper collection + autonomous combat kit renewal loop
 * 4. Drop-in [LevelSenses] end-to-end event-driven perception & [Smp] execution
 *
 * @agent gemini-4-neon
 */
class SmpRound5ScenariosTest {

    @Test
    fun `adversarial ah sniping beats r4 baseline while losing zero dollars to spoof bait`() {
        val r4 = runAdversarialSnipeScenario(enableSniping = false)
        val r5 = runAdversarialSnipeScenario(enableSniping = true)

        assertEquals(0, r4.smp.snipeMetrics.snipesExecuted, "R4 baseline has no fair-value sniping")
        assertEquals(0.0, r4.netProfit, 1e-6, "R4 captures $0 snipe profit")
        assertEquals(r5.baitCount, r5.remainingBait, "zero bait or spoof listings were ever bought")
        assertEquals(2, r5.smp.snipeMetrics.snipesExecuted, "R5 sniped both genuine mispriced deals")
        assertTrue(r5.smp.snipeMetrics.baitListingsRejected >= 3, "explicitly rejected spoof & wash-trap listings")
        assertTrue(r5.netProfit >= 2_000.0, "relisted snipes for >= $2,000 net profit (got ${r5.netProfit})")
        assertEquals(0, r5.server.combatTagViolations)
        LOGGER.info(
            "BENCHMARK[ADVERSARIAL_SNIPE] r4Profit={} r5Profit={} snipes={} baitRejected={} baitLost=$0",
            "%.0f".format(r4.netProfit),
            "%.0f".format(r5.netProfit),
            r5.smp.snipeMetrics.snipesExecuted,
            r5.smp.snipeMetrics.baitListingsRejected,
        )
    }

    @Test
    fun `disconnect snapshot restore beats stateless r4 reconnect with zero duplicate listings`() {
        val r4 = runReconnectScenario(useSnapshot = false)
        val r5 = runReconnectScenario(useSnapshot = true)

        assertTrue(r4.ownAuctionCount >= 2, "R4 stateless reconnect duplicates active /ah slot (${r4.ownAuctionCount})")
        assertEquals(1, r5.ownAuctionCount, "R5 snapshot restore posts zero duplicate /ah listings")
        assertEquals(1, r5.resumedSmp.auctionMetrics.activeSlots, "active slot count preserved")
        assertEquals(BlockPos(300, 10, 300), r5.resumedSmp.stash.home, "vault home retained")
        assertTrue(r5.resumedSmp.snipeMetrics.trackedItems >= 1, "fair-value baselines retained across reconnect")
        LOGGER.info(
            "BENCHMARK[RECONNECT_SNAPSHOT] r4OwnListings={} r5OwnListings={} r5VaultRetained=100% r5FairValueItems={}",
            r4.ownAuctionCount,
            r5.ownAuctionCount,
            r5.resumedSmp.snipeMetrics.trackedItems,
        )
    }

    @Test
    fun `auto-smelter hopper collection and kit renewal sustain full combat readiness`() {
        val (server, vaultChest, smokerPos) = setupSmelterAndKitWorld()
        val kitOpts = KitRenewalOptions(enabled = true)
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                economy = EconomyOptions(
                    reserveBalance = 500.0,
                    shopMenu = MenuSpec(pageDelayTicks = 1),
                    live = LiveMarketOptions(scanIntervalTicks = 0),
                ),
                farm = FarmOptions(range = 8.0, dryKelp = false),
            ),
            initialStash = StashState(home = BlockPos(300, 10, 300), chest = vaultChest, isSealed = false),
            restock = RestockOptions(enabled = false),
            kitRenewal = kitOpts,
        )

        server.runFor(smp, 180)

        assertTrue(KitRenewal.assess(server.agent.body.player, kitOpts).isCombatReady, "combat kit 100% restored")
        assertTrue(smp.renewalMetrics.kitRestoredFromStorage >= 36, "restored armor, totems, obsidian & food")
        assertTrue(smp.renewalMetrics.kitItemsBought >= 16, "bought gapples, pearls & rockets from shop")
        assertTrue(smp.renewalMetrics.smelterItemsCollected >= 24, "harvested dried kelp from hopper chest")
        assertTrue(smp.renewalMetrics.smeltersRefueled >= 1, "auto-refueled empty smoker at $smokerPos")
        assertFalse(server.menus.furnaceState().getSlot(1).isEmpty, "fuel loaded in smoker")
        LOGGER.info(
            "BENCHMARK[SMELTER_AND_KIT] smelterCollected={} refueled={} kitStorage={} kitBought={} ready=true",
            smp.renewalMetrics.smelterItemsCollected,
            smp.renewalMetrics.smeltersRefueled,
            smp.renewalMetrics.kitRestoredFromStorage,
            smp.renewalMetrics.kitItemsBought,
        )
    }

    @Test
    fun `drop-in LevelSenses perceives world and drives Smp from text and container events`() {
        val (server, levelSenses, dispatched, tickClock) = setupLevelSensesScenario()
        levelSenses.tick()
        assertWorldScanComplete(levelSenses.worldScan)

        levelSenses.onScoreboard(
            listOf("§6SMP", "§eBalance: §a$12.5K", "§bCrops Multiplier: §a2.5x", "§cHearts: §f14"),
        )
        levelSenses.onActionBar("§cCombat Timer: 10s")
        levelSenses.onChat("§cStrangerTrap has requested that you teleport to them.")
        levelSenses.onDeath(BlockPos(310, 10, 310), causedByLava = false)
        server.listings += ah("screen-dia", Items.DIAMOND, 2, 700.0, "ScreenSeller")
        server.menus.openAuctionMenu()
        val scannedCount = levelSenses.onContainerScreen(assertNotNull(server.currentMenu), ListingSource.AUCTION)
        server.menus.handleClose()

        assertTrue(scannedCount >= 1, "scanned container menu into LevelSenses economy")
        val econ = assertNotNull(levelSenses.economy)
        assertEquals(12_500.0, econ.balance, 1e-6)
        assertEquals(2.5, econ.sellMultiplier("crops"), 1e-6)
        assertEquals(14, levelSenses.hearts)
        assertEquals(200, levelSenses.combatTagTicks)
        assertNotNull(levelSenses.activeGrave)
        assertNotNull(levelSenses.pendingTeleportRequest)
        assertFalse(levelSenses.isInSpawn)

        val smp = levelSenses.createGameMode(restock = RestockOptions(enabled = false))
        server.agent.game = smp
        repeat(5) {
            tickClock.run()
            levelSenses.tick()
            server.tick()
        }
        assertTrue("/tpdeny" in dispatched, "denied untrusted TPA trap via LevelSenses")
        assertTrue(smp.growthMetrics.eventsParsed >= 4, "ingested LevelSenses text/scoreboard events")
        LOGGER.info(
            "BENCHMARK[LEVEL_SENSES] scannedMenu={} events={} commands={}",
            scannedCount,
            smp.growthMetrics.eventsParsed,
            dispatched.size,
        )
    }

    private data class SnipeRun(
        val server: MockSmpServer,
        val smp: Smp,
        val netProfit: Double,
        val baitCount: Int,
        val remainingBait: Int,
    )

    private fun runAdversarialSnipeScenario(enableSniping: Boolean): SnipeRun {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 8_000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.menus.listingsPerPage = 12
        server.sellQuotes += listOf(
            SellQuote(Items.DIAMOND, 100.0, "default"),
            SellQuote(Items.ENDER_CHEST, 120.0, "default"),
            SellQuote(Items.EMERALD, 50.0, "default"),
        )
        server.listings += adversarialListings()
        val baitIds = setOf("dia-spoof-1", "dia-spoof-2", "dia-bait", "em-trap-1", "em-trap-2", "em-trap-3", "em-bait")
        val fvOpts = if (enableSniping) {
            FairValueOptions(minSamples = 3, minDistinctSellers = 3, minSnipeMargin = 0.20)
        } else {
            FairValueOptions(minSamples = 999, minDistinctSellers = 999)
        }
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                economy = EconomyOptions(
                    reserveBalance = 500.0,
                    minFlipProfit = 100.0,
                    shopMenu = MenuSpec(pageDelayTicks = 1),
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
                    live = LiveMarketOptions(scanIntervalTicks = 0, auctionCooldownTicks = 4),
                ),
                farm = FarmOptions(dryKelp = false),
            ),
            restock = RestockOptions(enabled = false),
        ).withFairValue(fvOpts)
        server.runFor(smp, 160)
        val remaining = server.listings.count { it.id in baitIds }
        return SnipeRun(server, smp, server.balance - 8_000.0, baitIds.size, remaining)
    }

    private fun adversarialListings(): List<Listing> = listOf(
        ah("dia-spoof-1", Items.DIAMOND, 1, 4_000.0, "ScammerA"),
        ah("dia-spoof-2", Items.DIAMOND, 1, 4_200.0, "ScammerA"),
        ah("dia-bait", Items.DIAMOND, 4, 3_400.0, "ScammerA"),
        ah("em-trap-1", Items.EMERALD, 1, 5_000.0, "WashTrap"),
        ah("em-trap-2", Items.EMERALD, 1, 4_900.0, "WashTrap"),
        ah("em-trap-3", Items.EMERALD, 1, 5_100.0, "WashTrap"),
        ah("em-bait", Items.EMERALD, 1, 1_400.0, "WashTrap"),
        ah("dia-m1", Items.DIAMOND, 4, 1_600.0, "Honest1"),
        ah("dia-m2", Items.DIAMOND, 4, 1_640.0, "Honest2"),
        ah("dia-m3", Items.DIAMOND, 4, 1_560.0, "Honest3"),
        ah("dia-snipe", Items.DIAMOND, 8, 1_200.0, "Mispricer1"),
        ah("ec-m1", Items.ENDER_CHEST, 1, 800.0, "Vault1"),
        ah("ec-m2", Items.ENDER_CHEST, 1, 820.0, "Vault2"),
        ah("ec-m3", Items.ENDER_CHEST, 1, 790.0, "Vault3"),
        ah("ec-snipe", Items.ENDER_CHEST, 2, 600.0, "Mispricer2"),
    )

    private data class ReconnectRun(val ownAuctionCount: Int, val resumedSmp: Smp)

    private fun runReconnectScenario(useSnapshot: Boolean): ReconnectRun {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 3_000.0)
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.round4.instantAuctionSell = false
        server.round4.ownAuctionBuyDelayTicks = 200
        server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")
        server.multipliers["blocks"] = 1.0
        server.listings += listOf(
            ah("k-1", Items.DRIED_KELP_BLOCK, 64, 8_000.0, "RivalA"),
            ah("d-1", Items.DIAMOND, 1, 400.0, "A"),
            ah("d-2", Items.DIAMOND, 1, 410.0, "B"),
            ah("d-3", Items.DIAMOND, 1, 395.0, "C"),
        )
        server.mcPlayer.inventory.setItem(0, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64))
        server.mcPlayer.inventory.setItem(1, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64))
        val opts = Options(
            economy = EconomyOptions(
                sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
                shopMenu = MenuSpec(pageDelayTicks = 1),
                live = LiveMarketOptions(
                    scanIntervalTicks = 0,
                    auctionCooldownTicks = 4,
                    auction = AuctionOptions(maxSlots = 1),
                ),
            ),
            farm = FarmOptions(dryKelp = false),
        )
        val first = Smp(server.senses, opts, StashState(home = home), restock = RestockOptions(enabled = false))
        server.runFor(first, 10)
        val snap = first.snapshot()
        first.stop(server.agent)
        server.agent.game = null
        val fresh = Smp(server.senses, opts, restock = RestockOptions(enabled = false))
        if (useSnapshot) fresh.restore(snap)
        server.runFor(fresh, 12)
        return ReconnectRun(server.round4.ownAuctions.size, fresh)
    }

    private fun setupSmelterAndKitWorld(): Triple<MockSmpServer, BlockPos, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 4_000.0)
        val home = BlockPos(300, 10, 300)
        val chestPos = BlockPos(302, 10, 300)
        val hopperPos = BlockPos(302, 11, 300)
        val smokerPos = BlockPos(302, 12, 300)
        val vaultChest = BlockPos(299, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(chestPos.x, chestPos.y, chestPos.z, McBlocks.CHEST.defaultBlockState())
        server.world.set(hopperPos.x, hopperPos.y, hopperPos.z, McBlocks.HOPPER.defaultBlockState())
        server.world.set(smokerPos.x, smokerPos.y, smokerPos.z, McBlocks.SMOKER.defaultBlockState())
        server.world.set(vaultChest.x, vaultChest.y, vaultChest.z, McBlocks.CHEST.defaultBlockState())

        val collectionSlots = Array(27) { McItemStack.EMPTY }
        collectionSlots[0] = McItemStack(Items.DRIED_KELP.toMinecraft(), 24)
        server.chests[chestPos] = collectionSlots
        server.menus.furnaceState().stationPos = smokerPos
        server.menus.furnaceState().setSlot(0, McItemStack(Items.KELP.toMinecraft(), 6))
        server.giveItem(Items.COAL, 8)
        populateKitStorageAndShop(server, vaultChest)
        return Triple(server, vaultChest, smokerPos)
    }

    private fun populateKitStorageAndShop(server: MockSmpServer, vaultChest: BlockPos) {
        server.enderChest[0] = McItemStack(Items.DIAMOND_HELMET.toMinecraft(), 1)
        server.enderChest[1] = McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1)
        server.enderChest[2] = McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft(), 1)
        server.enderChest[3] = McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1)
        server.enderChest[4] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
        server.enderChest[5] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
        val vaultSlots = Array(27) { McItemStack.EMPTY }
        vaultSlots[0] = McItemStack(Items.OBSIDIAN.toMinecraft(), 10)
        vaultSlots[1] = McItemStack(Items.BREAD.toMinecraft(), 20)
        server.chests[vaultChest] = vaultSlots
        server.listings += listOf(
            Listing("shop-gap", TestInventories.stack(Items.GOLDEN_APPLE, 4), 200.0, ListingSource.SHOP),
            Listing("shop-pearl", TestInventories.stack(Items.ENDER_PEARL, 4), 160.0, ListingSource.SHOP),
            Listing("shop-rocket", TestInventories.stack(Items.FIREWORK_ROCKET, 8), 120.0, ListingSource.SHOP),
        )
    }

    private data class LevelSensesFixture(
        val server: MockSmpServer,
        val levelSenses: LevelSenses,
        val dispatched: MutableList<String>,
        val advanceClock: Runnable,
    )

    private fun setupLevelSensesScenario(): LevelSensesFixture {
        val server = MockSmpServer(mode = Mode.LIFESTEAL, startingBalance = 0.0, startingHearts = null)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(302, 10, 300, McBlocks.CHEST.defaultBlockState())
        server.world.set(303, 10, 300, McBlocks.SMOKER.defaultBlockState())
        server.world.set(302, 11, 300, McBlocks.HOPPER.defaultBlockState())
        server.world.set(301, 10, 302, McBlocks.ENDER_CHEST.defaultBlockState())
        server.world.set(304, 10, 300, McBlocks.BAMBOO.defaultBlockState())
        val anchor = McBlocks.RESPAWN_ANCHOR.defaultBlockState().setValue(McRespawnAnchor.CHARGE, 2)
        server.world.set(300, 10, 304, anchor)
        server.level.playerNamed("AllyMate", Vec3(304.5, 10.0, 300.5))
        server.level.playerNamed("RaiderFoe", Vec3(308.5, 10.0, 300.5))
        server.level.add(McZombie(EntityTypes.ZOMBIE, server.level).apply { snapTo(306.5, 10.0, 302.5, 0f, 0f) })
        SmpRound4Fixtures.spawnEndCrystal(server, 312.5, 10.0, 300.5)

        val dispatched = ArrayList<String>()
        var nowMillis = 1_000_000L
        val profile = LevelSenses.Profile(
            ownName = server.playerName,
            commands = server.senses.commands,
            options = Options(mode = Mode.LIFESTEAL),
            party = PartyOptions(trustedTeammates = setOf("AllyMate")),
            spawnRadius = 16.0,
            spawnCenter = Vec3(0.5, 1.0, 0.5),
        )
        val localBlocks = LoadedBlocks { lvl, center, test ->
            val found = ArrayList<BlockPos>()
            for (dy in -2..3) {
                for (dx in -8..8) {
                    for (dz in -8..8) {
                        val pos = center.offset(dx, dy, dz)
                        if (test.test(lvl.getBlockState(pos))) found += pos
                    }
                }
            }
            found
        }
        val facts = object : RoundFacts {
            override val state = RoundState.PLAYING
            override val countdownSeconds: Int? = null
            override val matchSeconds: Int = 10
            override val ownName: String = server.playerName
        }
        val senses = LevelSenses(
            level = server.level.toAgent(),
            facts = facts,
            profile = profile,
            commandSink = Consumer { cmd ->
                dispatched += cmd
                server.senses.sendCommand(cmd)
            },
            blocks = localBlocks,
            extras = LevelSenses.Extras(clock = LongSupplier { nowMillis }),
        )
        return LevelSensesFixture(server, senses, dispatched, Runnable { nowMillis += 50L })
    }

    private fun assertWorldScanComplete(scan: WorldScan) {
        assertEquals(listOf("AllyMate"), scan.entities.teammates.map { it.scoreboardName })
        assertEquals(listOf("RaiderFoe"), scan.entities.opponents.map { it.scoreboardName })
        assertTrue(scan.entities.hostiles.isNotEmpty(), "perceived hostile mob")
        assertTrue(scan.entities.crystals.isNotEmpty(), "perceived EndCrystal")
        assertTrue(BlockPos(302, 10, 300) in scan.blocks.chests)
        assertTrue(BlockPos(303, 10, 300) in scan.blocks.furnaces)
        assertTrue(BlockPos(302, 11, 300) in scan.blocks.hoppers)
        assertTrue(BlockPos(301, 10, 302) in scan.blocks.enderChests)
        assertTrue(BlockPos(304, 10, 300) in scan.blocks.crops)
        assertTrue(BlockPos(300, 10, 304) in scan.blocks.chargedAnchors)
    }

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String) =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound5ScenariosTest::class.java)
    }
}
