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
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import org.slf4j.LoggerFactory
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Multi-scenario end-to-end tests and benchmarks for [Smp] across economy trading, hidden-base stashing, combat-tag
 * and warmup discipline, heart-stealing survival, teleport-trap defense and underground grave recovery.
 *
 * @agent gemini-4-neon
 */
class SmpScenariosTest {

    @Test
    fun `economy SMP leaves spawn via warmup, builds hidden sealed stash, flips orders, sells and upgrades gear`() {
        val (server, smp) = economyScenario()
        server.runFor(smp, 900)

        assertEquals(0, server.combatTagViolations, "never issue blocked commands while combat-tagged")
        assertEquals(0, server.warmupsCanceled, "must stand completely still during teleport warmup")
        assertTrue(server.warmupsCompleted >= 1, "completed /rtp warmup out of spawn")

        val home = assertNotNull(
            server.serverHome,
            "server home set inside hidden base (phase=${smp.phase}, pos=${server.mcPlayer.blockPosition()}, " +
                "above2=${server.world.getBlockState(BlockPos(288, 9, 300))}, " +
                "cmds=${server.commandLog}, steps=${server.stepLog.takeLast(12)})",
        )
        val offsetFromLanding = home.distToCenterSqr(
            server.wildLanding.x + 0.5,
            home.y.toDouble(),
            server.wildLanding.z + 0.5,
        )
        assertTrue(offsetFromLanding >= 12.0 * 12.0, "base built >= 12 blocks away from /rtp landing")
        assertTrue(smp.survivalMetrics.baseBuilt, "base marked built")
        assertTrue(smp.stash.isSealed, "hidden base entrance sealed overhead")
        assertTrue(server.setHomeConfirmCount >= 1)

        assertTrue(smp.metrics.flipsExecuted >= 1, "executed profitable AH-to-order flip")
        val flipProfitMargin = (16 * 260.0 - server.flipSpent) / server.flipSpent
        assertTrue(flipProfitMargin >= 2.0, "flip margin should exceed 200%, got $flipProfitMargin")
        assertTrue(smp.metrics.itemsSold >= 34, "sold flipped kelp + bamboo blocks (${smp.metrics.itemsSold})")
        assertTrue(server.totalEarned >= 6000.0, "total revenue >= $6000, got ${server.totalEarned}")
        val earnedPerMinute = server.totalEarned / (server.ticksElapsed / 1200.0)
        assertTrue(earnedPerMinute >= 8000.0, "earning rate >= $8000/min, got $earnedPerMinute")

        assertTrue(server.agent.body.player.inventory.countItem(Items.DIAMOND_SWORD) >= 1, "bought Diamond Sword")
        assertTrue(server.agent.body.player.inventory.countItem(Items.ENDER_PEARL) >= 4, "bought escape pearls")

        assertTrue(server.stashedEnderChestCount() >= 12, "stashed diamonds in /ec")
        val stashedBeforeDeath = server.stashedEnderChestValue()
        val lostOnDeath = server.simulateDeath()
        val retentionRatio = stashedBeforeDeath / (stashedBeforeDeath + lostOnDeath)
        assertEquals(stashedBeforeDeath, server.stashedEnderChestValue(), "ender chest survives death untouched")
        assertTrue(retentionRatio >= 0.70, "stash protected >= 70% of wealth on death, got $retentionRatio")
        LOGGER.info(
            "BENCHMARK[ECONOMY] ticks={} earned={} perMin={} margin={} sold={} bought={} stashed={} ret={}",
            server.ticksElapsed,
            server.totalEarned,
            "%.0f".format(earnedPerMinute),
            "%.2f".format(flipProfitMargin),
            smp.metrics.itemsSold,
            smp.metrics.itemsBought,
            server.stashedEnderChestCount(),
            "%.2f".format(retentionRatio),
        )
    }

    private fun economyScenario(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1800.0, warmupDurationTicks = 100)
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 3.0, "crops"),
            SellQuote(Items.BAMBOO_BLOCK, 50.0, "blocks"),
            SellQuote(Items.DRIED_KELP_BLOCK, 80.0, "blocks"),
        )
        server.conversions += Conversion(Items.BAMBOO, 9, Items.BAMBOO_BLOCK, 1, 0.0)
        server.buyOrders += listOf(
            BuyOrder("ord-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32),
            BuyOrder("ord-bamboo", Items.BAMBOO_BLOCK, 160.0, remaining = 40),
        )
        server.listings += listOf(
            Listing("ah-kelp", TestInventories.stack(Items.DRIED_KELP_BLOCK, 16), 1200.0, ListingSource.AUCTION),
            Listing("shop-stone", TestInventories.stack(Items.STONE_SWORD, 1), 100.0, ListingSource.SHOP, "Combat"),
            Listing("shop-iron", TestInventories.stack(Items.IRON_SWORD, 1), 400.0, ListingSource.SHOP, "Combat"),
            Listing(
                "shop-diamond",
                TestInventories.stack(Items.DIAMOND_SWORD, 1),
                1400.0,
                ListingSource.SHOP,
                "Combat",
            ),
            Listing("shop-pearls", TestInventories.stack(Items.ENDER_PEARL, 4), 300.0, ListingSource.SHOP, "Utility"),
        )
        server.giveItem(Items.STONE_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 32)
        server.giveItem(Items.CHEST, 1)
        server.giveItem(Items.DIAMOND, 12)
        server.giveItem(Items.BAMBOO_BLOCK, 18)

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                teleport = TeleportOptions(warmupTicks = 100, settleTicks = 5),
                economy = EconomyOptions(
                    reserveBalance = 400.0,
                    minFlipMargin = 0.25,
                    minFlipProfit = 200.0,
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2),
                    shopMenu = MenuSpec(pageDelayTicks = 2),
                    orderMenu = MenuSpec(pageDelayTicks = 2),
                ),
                stash = StashOptions(minBaseOffset = 12.0, minStashItems = 4),
            ),
        )
        return server to smp
    }

    @Test
    fun `warmup aborts on hit, holds out 15s combat tag with zero violations, equips totem and teleports after`() {
        val server = MockSmpServer(
            mode = Mode.ECONOMY,
            warmupDurationTicks = 100,
            combatTagDurationTicks = 300,
        )
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        // Place bot at spawn so it tries /home base warmup
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 2)
        val enemy = server.level.playerNamed("Raider", Vec3(5.5, 1.0, 0.5))
        enemy.inventory.setItem(0, McItemStack(Items.NETHERITE_SWORD.toMinecraft(), 1))
        enemy.inventory.setItem(38, McItemStack(Items.NETHERITE_CHESTPLATE.toMinecraft(), 1))
        server.opponents += "Raider"

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                teleport = TeleportOptions(warmupTicks = 100, settleTicks = 5),
            ),
        )
        server.agent.game = smp

        // Put enemy far initially so warmup starts cleanly
        enemy.snapTo(40.5, 1.0, 0.5, 0f, 0f)
        server.runFor(smp, 40)

        // Enemy closes in and hits the bot mid-warmup -> triggers 300-tick (15s) combat tag!
        enemy.snapTo(3.5, 1.0, 0.5, 0f, 0f)
        server.triggerPvpHit(enemy, damage = 6f)
        server.runFor(smp, 10)

        // Immediately aborted warmup, equipped offhand totem, retreating/pearling away!
        assertEquals(1, server.warmupsCanceled)
        assertTrue(
            server.agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING),
            "totem swapped into offhand under attack",
        )
        assertEquals(0, server.combatTagViolations)

        // Move enemy away while combat tag counts down the full 300 ticks
        enemy.snapTo(60.5, 1.0, 60.5, 0f, 0f)
        server.runFor(smp, 290)
        assertEquals(0, server.combatTagViolations, "zero blocked commands throughout entire 15s combat tag")
        assertTrue(server.combatTagTicks == 0, "combat tag expired")

        // Once combat tag expires, /home base completes cleanly after full 100-tick warmup
        server.runFor(smp, 160)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.warmupsCompleted >= 1, "completed /home after combat tag expired")
        assertTrue(
            home.closerToCenterThan(server.agent.body.player.position(), 4.0),
            "arrived safely at home base",
        )
    }

    @Test
    fun `lifesteal SMP banks surplus hearts into ender chest and retreats home when critically low on hearts`() {
        val server = MockSmpServer(
            mode = Mode.LIFESTEAL,
            startingBalance = 2000.0,
            startingHearts = 15,
            warmupDurationTicks = 60,
            combatTagDurationTicks = 120,
        )
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        // Start in wilderness near home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.LIFESTEAL,
                teleport = TeleportOptions(warmupTicks = 60, settleTicks = 5),
                lifesteal = LifestealOptions(criticalHearts = 4, safeHeartBuffer = 12, withdrawAmount = 1),
                stash = StashOptions(minStashItems = 1),
            ),
        )

        // Phase A: surplus hearts (15 > 12) are withdrawn and stashed into /ec!
        server.runFor(smp, 120)
        assertEquals(12, server.hearts, "withdrew excess hearts down to safe buffer 12")
        assertEquals(3, smp.survivalMetrics.heartsWithdrawn)
        assertTrue(server.stashedEnderChestCount() >= 3, "withdrawn hearts safely banked in /ec")
        assertEquals(0, server.combatTagViolations)

        // Phase B: bot roams away from home, drops to critical 3 hearts, encounters enemy -> flees, never fights, then /home!
        server.mcPlayer.snapTo(330.5, 10.0, 330.5, 0f, 0f)
        server.hearts = 3
        val hunter = server.level.playerNamed("Hunter", Vec3(335.5, 10.0, 330.5))
        server.opponents += "Hunter"
        server.giveItem(Items.DIAMOND_SWORD, 1) // even armed, critical hearts must retreat!

        val decision = Combat.assess(server.agent, server.senses, Options(mode = Mode.LIFESTEAL), hunter.toAgent())
        assertTrue(decision is CombatDecision.Flee, "lifesteal critical hearts refuses PvP even when armed")

        // Hunter lands a hit -> combat tagged for 120 ticks -> must hold out tag with 0 violations, then /home
        server.triggerPvpHit(hunter, damage = 2f)
        server.runFor(smp, 20)
        hunter.snapTo(400.5, 10.0, 400.5, 0f, 0f)
        server.runFor(smp, 220)

        assertEquals(0, server.combatTagViolations, "zero violations during lifesteal combat tag")
        assertTrue(server.warmupsCompleted >= 1, "teleported home once combat tag cleared")
        assertTrue(home.closerToCenterThan(server.agent.body.player.position(), 4.0), "safely back at home base")
    }

    @Test
    fun `coop SMP rejects untrusted TPA traps, trusts teammates and protects teammate builds`() {
        val server = MockSmpServer(mode = Mode.COOP, warmupDurationTicks = 40)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.teammates += "Ally"

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.COOP,
                teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
            ),
        )
        server.pendingRequest = TeleportRequest(sender = "Trapper", isHere = true, isTeammate = false)
        server.runFor(smp, 5)
        assertEquals(1, server.tpaDenied)
        assertEquals(1, smp.survivalMetrics.tpaTrapsDenied)
        assertTrue("/tpdeny" in server.commandLog)

        server.pendingRequest = TeleportRequest(sender = "Ally", isHere = false, isTeammate = true)
        server.runFor(smp, 5)
        assertEquals(1, server.tpaAccepted)
        assertTrue("/tpaccept" in server.commandLog)

        val protectedSpot = BlockPos(314, 10, 300)
        server.protectedRegion += protectedSpot
        assertFalse(server.senses.canModify(protectedSpot))

        val beforeSetHome = server.setHomeConfirmCount
        val movedPos = BlockPos(305, 10, 305)
        server.mcPlayer.snapTo(305.5, 10.0, 305.5, 0f, 0f)
        assertTrue(Teleports.setServerHome(server.senses, movedPos))
        assertEquals(beforeSetHome + 1, server.setHomeConfirmCount)
        assertEquals(movedPos, server.serverHome)
    }

    @Test
    fun `coop SMP recovers distant graves via menu, skips lava or expired graves and farms at base`() {
        val server = MockSmpServer(mode = Mode.COOP, warmupDurationTicks = 40)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.COOP,
                teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
            ),
        )

        val gravePos = BlockPos(330, 10, 300)
        server.placeGrave(
            pos = gravePos,
            loot = listOf(
                McItemStack(Items.DIAMOND_PICKAXE.toMinecraft(), 1),
                McItemStack(Items.IRON_INGOT.toMinecraft(), 24),
            ),
        )
        server.runFor(smp, 140)
        assertEquals(1, smp.survivalMetrics.gravesRecovered)
        assertNull(server.activeGrave, "grave cleared after looting")
        assertTrue(server.agent.body.player.inventory.countItem(Items.DIAMOND_PICKAXE) >= 1)
        assertTrue(server.agent.body.player.inventory.countItem(Items.IRON_INGOT) >= 24)

        val lavaGrave = BlockPos(335, 10, 300)
        server.placeGrave(
            pos = lavaGrave,
            loot = listOf(McItemStack(Items.COBBLESTONE.toMinecraft(), 8)),
            causedByLava = true,
        )
        val lavaReason = Graves.skipReason(assertNotNull(server.activeGrave), server.clockMillis, 0, GraveOptions())
        assertEquals("lava death", lavaReason)
        server.runFor(smp, 10)
        assertEquals(1, smp.survivalMetrics.gravesRecovered, "did not attempt lava grave")

        val expiredGrave = Grave(BlockPos(340, 10, 300), createdAtMillis = 0L)
        assertEquals("expired", Graves.skipReason(expiredGrave, server.clockMillis + 90_000_000L, 0, GraveOptions()))
        val retryGrave = Grave(BlockPos(340, 10, 300), server.clockMillis)
        assertEquals("max retries", Graves.skipReason(retryGrave, server.clockMillis, 3, GraveOptions()))

        server.world.set(302, 9, 300, McBlocks.DIRT.defaultBlockState())
        server.world.set(302, 10, 300, McBlocks.BAMBOO.defaultBlockState())
        server.world.set(302, 11, 300, McBlocks.BAMBOO.defaultBlockState())
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.runFor(smp, 80)
        assertTrue(smp.survivalMetrics.cropsHarvested >= 1, "harvested ripe bamboo at base")
    }

    @Test
    fun `cash crop farming routes directly into close-to-sell GUI with category multiplier`() {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 200.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.multipliers["crops"] = 2.0
        server.sellQuotes += SellQuote(Items.BAMBOO, 15.0, "crops")
        // Plant 4 ripe bamboo stalks around base
        for (dx in 2..5) {
            server.world.set(300 + dx, 9, 300, McBlocks.DIRT.defaultBlockState())
            server.world.set(300 + dx, 10, 300, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 11, 300, McBlocks.BAMBOO.defaultBlockState())
        }

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2)),
            ),
        )
        server.runFor(smp, 240)

        assertTrue(smp.survivalMetrics.cropsHarvested >= 4, "harvested all 4 bamboo stalks")
        assertTrue(smp.metrics.itemsSold >= 8, "sold harvested bamboo via close-to-sell /sell GUI")
        assertTrue(server.sellRevenue >= 240.0, "direct /sell revenue applied 2.0x crops multiplier ($30/bamboo)")
        assertEquals(0, server.combatTagViolations)
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpScenariosTest::class.java)
    }
}
