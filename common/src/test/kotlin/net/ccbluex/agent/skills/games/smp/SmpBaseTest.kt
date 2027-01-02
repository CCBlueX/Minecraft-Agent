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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.market.Arbitrage
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpBaseTest {

    @Test
    fun `leaves spawn, builds a hidden base and trades from there`() {
        val (server, smp) = newcomer()
        server.runFor(smp, 900)

        assertEquals(0, server.combatTagViolations)
        assertEquals(0, server.warmupsCanceled, "moved during a warmup")
        assertTrue(server.warmupsCompleted >= 1)

        val home = assertNotNull(server.serverHome, "no base in ${smp.phase} after ${server.commandLog}")
        val landing = server.wildLanding
        val distance = home.distToCenterSqr(landing.x + 0.5, home.y.toDouble(), landing.z + 0.5)
        assertTrue(distance >= 12.0 * 12.0, "base at $home next to the landing $landing")
        assertEquals(1, smp.done("BuildingBase"))
        assertTrue(assertNotNull(smp.session).stash.isSealed)
        assertTrue(server.setHomeConfirmCount >= 1)

        assertTrue(smp.done("Arbitrage") >= 1)
        val margin = (16 * 260.0 - server.flipSpent) / server.flipSpent
        assertTrue(margin >= 2.0, "margin of $margin")
        assertTrue(smp.count(Stat.ITEMS_SOLD) >= 34, "sold ${smp.count(Stat.ITEMS_SOLD)}")
        assertTrue(server.totalEarned >= 6000.0, "earned ${server.totalEarned}")
        val perMinute = server.totalEarned / (server.ticksElapsed / 1200.0)
        assertTrue(perMinute >= 8000.0, "earned $perMinute per minute")
        assertTrue(server.carried(Items.DIAMOND_SWORD) >= 1)
        assertTrue(server.carried(Items.ENDER_PEARL) >= 4)

        assertTrue(server.stashedEnderChestCount() >= 12)
        val stashed = server.stashedEnderChestValue()
        val kept = stashed / (stashed + server.simulateDeath())
        assertEquals(stashed, server.stashedEnderChestValue())
        assertTrue(kept >= 0.70, "kept $kept of its wealth")
    }

    private fun newcomer(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(startingBalance = 1800.0)
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 3.0, "crops"),
            SellQuote(Items.BAMBOO_BLOCK, 50.0, "blocks"),
            SellQuote(Items.DRIED_KELP_BLOCK, 80.0, "blocks"),
        )
        server.conversions += Conversion(Items.BAMBOO, 9, Items.BAMBOO_BLOCK, 1, 0.0)
        server.buyOrders += listOf(
            BuyOrder("order-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32),
            BuyOrder("order-bamboo", Items.BAMBOO_BLOCK, 160.0, remaining = 40),
        )
        server.listings += listOf(
            auction("kelp", Items.DRIED_KELP_BLOCK, 16, 1200.0),
            shopOffer("stone", Items.STONE_SWORD, 1, 100.0, "Combat"),
            shopOffer("iron", Items.IRON_SWORD, 1, 400.0, "Combat"),
            shopOffer("diamond", Items.DIAMOND_SWORD, 1, 1400.0, "Combat"),
            shopOffer("pearls", Items.ENDER_PEARL, 4, 300.0, "Utility"),
        )
        server.giveItem(Items.STONE_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 32)
        server.giveItem(Items.CHEST, 1)
        server.giveItem(Items.DIAMOND, 12)
        server.giveItem(Items.BAMBOO_BLOCK, 18)
        val economy = quickEconomy(pageDelayTicks = 2, scanIntervalTicks = 600)
        val options = Options(
            teleport = TeleportOptions(warmupTicks = 100, settleTicks = 5),
            economy = economy.copy(reserveBalance = 400.0, minMargin = 0.25, minProfit = 200.0),
        )
        return server to smpOf(server.senses, options)
    }

    @Test
    fun `banks spare hearts and goes home when few are left`() {
        val server = MockSmpServer(
            mode = Mode.LIFESTEAL,
            startingBalance = 2000.0,
            startingHearts = 15,
            warmupDurationTicks = 60,
            combatTagDurationTicks = 120,
        ).livingAt(HOME)
        val options = Options(
            mode = Mode.LIFESTEAL,
            teleport = TeleportOptions(warmupTicks = 60, settleTicks = 5),
            lifesteal = LifestealOptions(criticalHearts = 4, safeHeartBuffer = 12),
            stash = StashOptions(minStashItems = 1),
        )
        val smp = smpOf(server.senses, options)
        server.runFor(smp, 120)
        assertEquals(12, server.hearts)
        assertEquals(3, smp.done("BankingHearts"))
        assertTrue(server.stashedEnderChestCount() >= 3)
        assertEquals(0, server.combatTagViolations)

        server.mcPlayer.snapTo(330.5, 10.0, 330.5, 0f, 0f)
        server.hearts = 3
        server.giveItem(Items.DIAMOND_SWORD, 1)
        val hunter = server.spawnOpponent("Hunter", Vec3(335.5, 10.0, 330.5))
        val combat = Session(server.agent, server.senses, SmpConfig(options)).defense.combat
        val decision = assertIs<CombatDecision.Flee>(combat.assess(hunter.toAgent()))
        assertEquals(FleeReason.CRITICAL_HEARTS, decision.reason)

        server.triggerPvpHit(hunter, damage = 2f)
        server.runFor(smp, 20)
        hunter.snapTo(400.5, 10.0, 400.5, 0f, 0f)
        server.runFor(smp, 220)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.warmupsCompleted >= 1)
        assertTrue(server.isAt(HOME, 4.0))
    }

    @Test
    fun `fetches a grave, leaves one in lava and farms on`() {
        val server = MockSmpServer(mode = Mode.COOP, warmupDurationTicks = 40).livingAt(HOME)
        val options = Options(
            mode = Mode.COOP,
            teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
        )
        val smp = smpOf(server.senses, options)
        val loot = listOf(mcStack(Items.DIAMOND_PICKAXE), mcStack(Items.IRON_INGOT, 24))
        server.placeGrave(BlockPos(330, 10, 300), loot)
        server.runFor(smp, 140)
        assertEquals(1, smp.done("RecoveringGrave"))
        assertNull(server.activeGrave)
        assertTrue(server.carried(Items.DIAMOND_PICKAXE) >= 1)
        assertTrue(server.carried(Items.IRON_INGOT) >= 24)

        server.placeGrave(BlockPos(335, 10, 300), listOf(mcStack(Items.COBBLESTONE, 8)), causedByLava = true)
        server.runFor(smp, 10)
        assertEquals(1, smp.done("RecoveringGrave"))
        assertNotNull(server.activeGrave)

        server.place(McBlocks.DIRT, BlockPos(302, 9, 300))
        server.place(McBlocks.BAMBOO, BlockPos(302, 10, 300), BlockPos(302, 11, 300))
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.runFor(smp, 80)
        assertTrue(smp.done("Farming") >= 1, "the lost grave kept it from farming")
    }

    @Test
    fun `gives up on graves in lava, old ones and after three tries`() {
        val options = GraveOptions()
        val now = 100_000_000L
        val grave = Grave(BlockPos(340, 10, 300), createdAtMillis = now)
        assertTrue(options.isWorthIt(grave, now, tries = 0))
        assertFalse(options.isWorthIt(grave.copy(causedByLava = true), now, tries = 0))
        assertFalse(options.isWorthIt(grave, now + 90_000_000L, tries = 0))
        assertFalse(options.isWorthIt(grave, now, tries = 3))
    }
}
