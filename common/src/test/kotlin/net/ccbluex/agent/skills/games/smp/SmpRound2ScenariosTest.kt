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
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.RespawnAnchorBlock as McRespawnAnchor

/**
 * End-to-end Round 2 SMP benchmarks: live lore-scanned market flipping with zero pre-filled quotes, modern crystal /
 * anchor / mace / totem-pop PvP defense with automatic restock, raid-compromise base evacuation, and continuous
 * stalk-preserving cash-crop farming with conditional kelp drying and undercut `/ah sell` listing.
 *
 * @agent gemini-4-neon
 */
class SmpRound2ScenariosTest {

    @Test
    fun `live lore-scanned economy discovers and executes flips with zero pre-filled quotes`() {
        val (server, smp) = liveScanScenario()
        val rawEconomy = assertNotNull(server.senses.economy)
        assertTrue(rawEconomy.listings.isEmpty(), "raw listings must be empty")
        assertTrue(rawEconomy.buyOrders.isEmpty(), "raw buyOrders must be empty")
        assertTrue(rawEconomy.sellQuotes.isEmpty(), "raw sellQuotes must be empty")

        server.runFor(smp, 320)

        assertTrue(smp.marketMetrics.menuScansCompleted >= 1, "completed live menu scan")
        assertTrue(smp.marketMetrics.menuPagesScanned >= 3, "scanned /ah, /orders and /shop pages")
        assertTrue(smp.metrics.flipsExecuted >= 2, "executed both lore-discovered flips (${smp.metrics.flipsExecuted})")
        assertTrue(server.orderRevenue >= 6700.0, "earned >= $6700 from menu-scanned flips, got ${server.orderRevenue}")
        val netProfit = server.balance - 2000.0
        assertTrue(netProfit >= 4600.0, "net flip profit >= $4600, got $netProfit")
        assertEquals(0, server.combatTagViolations)
        val earnedPerMin = server.totalEarned / (server.ticksElapsed / 1200.0)
        LOGGER.info(
            "BENCHMARK[LIVE_SCAN] ticks={} scans={} pages={} flips={} netProfit={} perMin={}",
            server.ticksElapsed,
            smp.marketMetrics.menuScansCompleted,
            smp.marketMetrics.menuPagesScanned,
            smp.metrics.flipsExecuted,
            "%.0f".format(netProfit),
            "%.0f".format(earnedPerMin),
        )
    }

    @Test
    fun `modern PvP detects crystal, charged anchor and diving mace threats`() {
        val server = MockSmpServer(mode = Mode.ECONOMY)
        server.mcPlayer.snapTo(325.5, 10.0, 300.5, 0f, 0f)

        val crystal = EndCrystal(server.level, 327.5, 10.0, 300.5)
        server.level.add(crystal)
        val crystalDecision = Combat.assess(server.agent, server.senses, Options(), null)
        val crystalEvade = assertIs<CombatDecision.EvadeHazard>(crystalDecision)
        assertEquals(HazardKind.END_CRYSTAL, crystalEvade.hazard)
        assertTrue(crystalEvade.elevate, "must elevate out of crystal foot exposure")
        crystal.discard()

        val anchorPos = BlockPos(327, 10, 300)
        val chargedAnchor = McBlocks.RESPAWN_ANCHOR.defaultBlockState().setValue(McRespawnAnchor.CHARGE, 2)
        server.world.set(anchorPos.x, anchorPos.y, anchorPos.z, chargedAnchor)
        val anchorState = server.world.getBlockState(anchorPos)
        val charges = anchorState.getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES)
        assertEquals(2, charges)
        val anchorDecision = Combat.assess(server.agent, server.senses, Options(), null)
        assertEquals(HazardKind.RESPAWN_ANCHOR, assertIs<CombatDecision.EvadeHazard>(anchorDecision).hazard)
        server.world.set(anchorPos.x, anchorPos.y, anchorPos.z, McBlocks.AIR.defaultBlockState())

        server.giveItem(Items.SHIELD, 1)
        val diver = server.level.playerNamed("MaceDiver", Vec3(327.5, 15.0, 300.5))
        diver.setOnGround(false)
        diver.setDeltaMovement(0.0, -0.6, 0.0)
        diver.inventory.setItem(0, McItemStack(Items.MACE.toMinecraft(), 1))
        server.opponents += "MaceDiver"
        val maceEvade = assertIs<CombatDecision.EvadeHazard>(
            Combat.assess(server.agent, server.senses, Options(), diver.toAgent()),
        )
        assertEquals(HazardKind.MACE_DROP, maceEvade.hazard)
        assertTrue(maceEvade.raiseShield, "must raise shield against diving mace threat")
        Combat.evadeStep(server.agent, maceEvade)
        assertTrue(server.shieldRaisedCount >= 1, "shield raised during mace evasion")
    }

    @Test
    fun `totem pop immediately restocks offhand and triggers pearl escape plus home after tag`() {
        val server = MockSmpServer(
            mode = Mode.ECONOMY,
            warmupDurationTicks = 40,
            combatTagDurationTicks = 120,
        )
        val home = BlockPos(270, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(310.5, 10.0, 300.5, 0f, 0f)
        val attacker = server.level.playerNamed("CrystalRaider", Vec3(307.5, 10.0, 300.5))
        attacker.inventory.setItem(0, McItemStack(Items.IRON_SWORD.toMinecraft(), 1))
        server.opponents += "CrystalRaider"
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1))
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 2)
        server.giveItem(Items.DIAMOND_SWORD, 1)

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3)),
        )
        server.runFor(smp, 2)
        assertEquals(2, Combat.countTotems(server.agent.body.player))

        server.triggerTotemPop(attacker)
        server.runFor(smp, 5)
        assertTrue(
            server.agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING),
            "immediately restocked spare totem into offhand",
        )
        assertTrue(smp.survivalMetrics.totemsRestocked >= 1, "recorded totem restock")
        assertTrue(server.pearlsThrown >= 1, "threw escape pearl on critical totem reserve")
        assertEquals(0, server.combatTagViolations)

        attacker.snapTo(420.5, 10.0, 420.5, 0f, 0f)
        server.runFor(smp, 220)
        assertEquals(0, server.combatTagViolations, "zero blocked commands while holding out tag")
        assertTrue(
            home.closerToCenterThan(server.agent.body.player.position(), 6.0),
            "teleported home automatically once combat tag expired",
        )
    }

    @Test
    fun `base compromise pulls valuables to ender chest, evacuates via rtp and builds new sealed vault`() {
        val (server, oldHome, initialStash) = compromisedVaultScenario()
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
                stash = StashOptions(minBaseOffset = 12.0, raidDetectRadius = 24.0),
            ),
            initialStash = initialStash,
        )

        val raider = server.level.playerNamed("BaseRaider", Vec3(oldHome.x + 14.0, 10.0, oldHome.z.toDouble()))
        server.world.set(oldHome.x, oldHome.y + 2, oldHome.z, McBlocks.AIR.defaultBlockState())
        val detected = Evacuation.detectCompromise(server.agent, server.senses, initialStash, Options())
        assertEquals(CompromiseReason.RAIDER_NEAR_BASE, assertNotNull(detected).reason)

        raider.snapTo(oldHome.x + 19.0, 10.0, oldHome.z.toDouble(), 0f, 0f)
        server.runFor(smp, 320)

        assertEquals(0, server.combatTagViolations)
        assertTrue(smp.survivalMetrics.basesEvacuated >= 1, "completed emergency base evacuation")
        assertTrue(
            server.stashedEnderChestCount() >= 17,
            "rescued chest diamonds & spare totem into /ec (got ${server.stashedEnderChestCount()})",
        )
        val newHome = assertNotNull(server.serverHome)
        assertNotEquals(oldHome, newHome, "overwrote /sethome to fresh distant vault")
        assertTrue(
            newHome.distToCenterSqr(oldHome.x + 0.5, oldHome.y.toDouble(), oldHome.z + 0.5) >= 100.0 * 100.0,
            "new vault is far away from compromised base ($oldHome -> $newHome)",
        )
        assertTrue(smp.stash.isSealed, "new vault is sealed overhead")
        assertTrue(server.setHomeConfirmCount >= 1, "double-confirmed /sethome overwrite")
        LOGGER.info(
            "BENCHMARK[EVACUATION] oldHome={} newHome={} ecSaved={} evacuated={} ticks={}",
            oldHome.toShortString(),
            newHome.toShortString(),
            server.stashedEnderChestCount(),
            smp.survivalMetrics.basesEvacuated,
            server.ticksElapsed,
        )
    }

    @Test
    fun `cash crop farm preserves bottom stalks, conditionally dries kelp and undercuts ah sell`() {
        val (server, smp, baseStalks) = cashCropFarmScenario()
        server.runFor(smp, 340)

        assertTrue(smp.marketMetrics.kelpDried >= 8, "dried kelp batch in smoker (${smp.marketMetrics.kelpDried})")
        assertTrue(smp.survivalMetrics.cropsHarvested >= 8, "harvested all 8 bamboo + sugar cane stalks")
        for (base in baseStalks) {
            val state = server.world.getBlockState(base)
            assertTrue(
                state.`is`(Blocks.BAMBOO) || state.`is`(Blocks.SUGAR_CANE),
                "base stalk at ${base.toShortString()} must remain intact for regrowth, got $state",
            )
            assertTrue(server.world.getBlockState(base.above()).isAir, "upper stalk harvested at ${base.above()}")
        }
        assertTrue(smp.marketMetrics.auctionsListed >= 1, "listed surplus farm crops via /ah sell")
        assertTrue(server.commandLog.any { it.startsWith("/ah sell ") }, "dispatched neutral /ah sell <price>")
        assertTrue(server.auctionRevenue >= 700.0, "earned auction undercut >= $700, got ${server.auctionRevenue}")
        val earnedPerMin = server.totalEarned / (server.ticksElapsed / 1200.0)
        assertTrue(earnedPerMin >= 4000.0, "farm + AH undercut revenue >= $4000/min, got $earnedPerMin")
        assertEquals(0, server.combatTagViolations)
        LOGGER.info(
            "BENCHMARK[FARM_AH] ticks={} harvested={} kelpDried={} ahListed={} ahRev={} totalEarned={} perMin={}",
            server.ticksElapsed,
            smp.survivalMetrics.cropsHarvested,
            smp.marketMetrics.kelpDried,
            smp.marketMetrics.auctionsListed,
            "%.0f".format(server.auctionRevenue),
            "%.0f".format(server.totalEarned),
            "%.0f".format(earnedPerMin),
        )
    }

    private fun liveScanScenario(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 2000.0, exposeRawEconomy = false)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.listings += listOf(
            Listing(
                "ah-kelp",
                TestInventories.stack(Items.DRIED_KELP_BLOCK, 16),
                1200.0,
                ListingSource.AUCTION,
                seller = "BulkSeller",
            ),
            Listing(
                "ah-bamboo",
                TestInventories.stack(Items.BAMBOO_BLOCK, 16),
                900.0,
                ListingSource.AUCTION,
                seller = "BambooKing",
            ),
        )
        server.buyOrders += listOf(
            BuyOrder("ord-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32, buyer = "MegaBuyer"),
            BuyOrder("ord-bamboo", Items.BAMBOO_BLOCK, 160.0, remaining = 32, buyer = "CraftBuyer"),
        )
        server.sellQuotes += SellQuote(Items.BAMBOO, 12.0, "crops")
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(
                    reserveBalance = 300.0,
                    minFlipMargin = 0.25,
                    minFlipProfit = 200.0,
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2),
                    shopMenu = MenuSpec(pageDelayTicks = 2),
                    orderMenu = MenuSpec(pageDelayTicks = 2),
                ),
            ),
        )
        return server to smp
    }

    private fun compromisedVaultScenario(): Triple<MockSmpServer, BlockPos, StashState> {
        val server = MockSmpServer(mode = Mode.ECONOMY, warmupDurationTicks = 40, combatTagDurationTicks = 80)
        val oldHome = BlockPos(298, 7, 298)
        val oldChest = BlockPos(299, 7, 298)
        val oldSeal = oldHome.above(2)
        server.world.set(oldHome.x, oldHome.y, oldHome.z, McBlocks.AIR.defaultBlockState())
        server.world.set(oldHome.x, oldHome.y + 1, oldHome.z, McBlocks.AIR.defaultBlockState())
        server.world.set(oldChest.x, oldChest.y, oldChest.z, McBlocks.CHEST.defaultBlockState())
        server.world.set(oldChest.x, oldChest.y + 1, oldChest.z, McBlocks.AIR.defaultBlockState())
        server.world.set(oldSeal.x, oldSeal.y, oldSeal.z, McBlocks.COBBLESTONE.defaultBlockState())
        server.chests[oldChest] = Array(27) { McItemStack.EMPTY }.also {
            it[0] = McItemStack(Items.DIAMOND.toMinecraft(), 16)
            it[1] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
            it[2] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
        }
        server.serverHome = oldHome
        server.mcPlayer.snapTo(oldHome.x + 0.5, oldHome.y.toDouble(), oldHome.z + 0.5, 0f, 0f)
        server.giveItem(Items.STONE_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 24)
        server.giveItem(Items.CHEST, 1)
        return Triple(server, oldHome, StashState(home = oldHome, chest = oldChest, isSealed = true, sealPos = oldSeal))
    }

    private fun cashCropFarmScenario(): Triple<MockSmpServer, Smp, List<BlockPos>> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 400.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.multipliers["crops"] = 1.0
        server.multipliers["blocks"] = 1.0
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 10.0, "crops"),
            SellQuote(Items.SUGAR_CANE, 12.0, "crops"),
            SellQuote(Items.KELP, 8.0, "crops"),
            SellQuote(Items.DRIED_KELP, 24.0, "crops"),
        )
        server.listings += listOf(
            Listing("ah-bamboo", TestInventories.stack(Items.BAMBOO, 8), 800.0, ListingSource.AUCTION),
            Listing("ah-cane", TestInventories.stack(Items.SUGAR_CANE, 8), 960.0, ListingSource.AUCTION),
        )
        server.conversions += Conversion(Items.KELP, 1, Items.DRIED_KELP, 1, processingCost = 20.0)
        assertFalse(SmpFarm.shouldDryKelp(server.economy, 16), "must skip drying when net margin is negative")
        server.conversions.clear()
        server.conversions += Conversion(Items.KELP, 1, Items.DRIED_KELP, 1, processingCost = 2.0)
        assertTrue(SmpFarm.shouldDryKelp(server.economy, 16), "must dry kelp when net margin is positive")

        server.world.set(300, 10, 298, McBlocks.SMOKER.defaultBlockState())
        server.giveItem(Items.KELP, 8)
        server.giveItem(Items.COAL, 2)
        val baseStalks = plantCropRows(server)
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2),
                    live = LiveMarketOptions(auctionCooldownTicks = 5),
                ),
                farm = FarmOptions(range = 12.0, replantGaps = true, dryKelp = true, dryBatchSize = 8),
            ),
        )
        return Triple(server, smp, baseStalks)
    }

    private fun plantCropRows(server: MockSmpServer): List<BlockPos> = buildList {
        for (dx in 2..5) {
            server.world.set(300 + dx, 9, 300, McBlocks.DIRT.defaultBlockState())
            server.world.set(300 + dx, 10, 300, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 11, 300, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 12, 300, McBlocks.BAMBOO.defaultBlockState())
            add(BlockPos(300 + dx, 10, 300))

            server.world.set(300 + dx, 9, 302, McBlocks.SAND.defaultBlockState())
            server.world.set(300 + dx, 9, 303, McBlocks.WATER.defaultBlockState())
            server.world.set(300 + dx, 10, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            server.world.set(300 + dx, 11, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            server.world.set(300 + dx, 12, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            add(BlockPos(300 + dx, 10, 302))
        }
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound2ScenariosTest::class.java)
    }
}
