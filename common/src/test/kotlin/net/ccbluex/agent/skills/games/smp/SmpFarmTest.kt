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
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.level.block.Block as McBlock
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpFarmTest {

    @Test
    fun `cuts crops above their lowest block, dries kelp and auctions the harvest`() {
        val server = MockSmpServer(startingBalance = 400.0).livingAt(HOME)
        server.multipliers["blocks"] = 1.0
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 10.0, "crops"),
            SellQuote(Items.SUGAR_CANE, 12.0, "crops"),
            SellQuote(Items.KELP, 8.0, "crops"),
            SellQuote(Items.DRIED_KELP, 24.0, "crops"),
        )
        server.listings += listOf(
            auction("bamboo", Items.BAMBOO, 8, 800.0),
            auction("cane", Items.SUGAR_CANE, 8, 960.0),
        )
        server.conversions += Conversion(Items.KELP, 1, Items.DRIED_KELP, 1, processingCost = 2.0)
        server.place(McBlocks.SMOKER, BlockPos(300, 10, 298))
        server.giveItem(Items.KELP, 8)
        server.giveItem(Items.COAL, 2)
        val stalks = plantRows(server, 302..305, height = 3)

        val options = Options(
            economy = quickEconomy(pageDelayTicks = 2, scanIntervalTicks = 600).copy(auctionCooldownTicks = 5),
            farm = FarmOptions(range = 12.0),
        )
        val smp = smpOf(server.senses, options)
        server.runFor(smp, 340)

        assertTrue(smp.done("DryingKelp") >= 8, "dried ${smp.done("DryingKelp")} kelp")
        assertTrue(smp.done("Farming") >= 8, "cut ${smp.done("Farming")} stalks")
        for (stalk in stalks) {
            assertTrue(isCrop(server.world.getBlockState(stalk)), "nothing grows at $stalk any more")
            assertTrue(server.world.getBlockState(stalk.above()).isAir, "never cut $stalk")
        }
        assertTrue(smp.count(Stat.AUCTIONS_LISTED) >= 1)
        assertTrue(server.commandLog.any { it.startsWith("/ah sell ") })
        assertTrue(server.auctionRevenue >= 700.0, "earned ${server.auctionRevenue} at auction")
        val perMinute = server.totalEarned / (server.ticksElapsed / 1200.0)
        assertTrue(perMinute >= 4000.0, "earned $perMinute per minute")
        assertEquals(0, server.combatTagViolations)
    }

    @Test
    fun `dries kelp only when that pays`() {
        val server = MockSmpServer()
        server.sellQuotes += listOf(
            SellQuote(Items.KELP, 8.0, "crops"),
            SellQuote(Items.DRIED_KELP, 24.0, "crops"),
        )
        fun isWorthDrying(cost: Double): Boolean {
            server.conversions.clear()
            server.conversions += Conversion(Items.KELP, 1, Items.DRIED_KELP, 1, processingCost = cost)
            return ProfitChains.bestChain(server.economy, Items.KELP, 16)?.steps.orEmpty().isNotEmpty()
        }
        assertFalse(isWorthDrying(cost = 20.0))
        assertTrue(isWorthDrying(cost = 2.0))
    }

    @Test
    fun `plants more rows, harvests more and stores the overflow`() {
        val chest = BlockPos(299, 10, 300)
        val server = MockSmpServer(startingBalance = 500.0).livingAt(HOME)
        server.placeChest(chest)
        prepareRows(server, 302..311)
        plantRows(server, 302..305, height = 2)
        val options = Options(
            farm = FarmOptions(range = 14.0, dryKelp = false, expandReserve = 0),
            restock = RestockOptions.NONE,
        )
        val smp = smpOf(server.senses, options, StashState(home = HOME, chest = chest))
        assertEquals(8, crops(server).size)

        runUntil(server, smp, 320) { smp.phase == "Idle" && smp.done("ExpandingFarm") >= 8 }
        val firstHarvest = smp.done("Farming")
        val planted = crops(server).size
        assertTrue(planted > 8, "$planted stalks after the first harvest")

        for (crop in crops(server)) server.world.set(crop.x, crop.y + 1, crop.z, blockAt(server, crop))
        repeat(31) { server.giveItem(Items.BAMBOO, 64) }
        runUntil(server, smp, 720) {
            smp.phase == "Idle" && smp.done("Farming") > firstHarvest && smp.done("StoringOverflow") > 0
        }
        val secondHarvest = smp.done("Farming") - firstHarvest
        assertTrue(crops(server).size >= 16, "${crops(server).size} stalks in the end")
        assertTrue(secondHarvest > firstHarvest, "cut $secondHarvest after $firstHarvest")
        assertTrue(smp.done("ExpandingFarm") >= 8, "planted ${smp.done("ExpandingFarm")}")
        assertTrue(smp.done("StoringOverflow") > 0)
        assertTrue(server.storedIn(chest) > 0)
    }

    private fun runUntil(server: MockSmpServer, smp: Smp, ticks: Int, isDone: () -> Boolean) {
        for (tick in 0 until ticks) {
            server.runFor(smp, 1)
            if (isDone()) return
        }
    }

    private fun prepareRows(server: MockSmpServer, xs: IntRange) {
        for (x in xs) {
            server.place(McBlocks.DIRT, BlockPos(x, 9, 300))
            server.place(McBlocks.SAND, BlockPos(x, 9, 302))
            server.place(McBlocks.WATER, BlockPos(x, 9, 303))
            server.place(McBlocks.COBBLESTONE, BlockPos(x, 10, 303))
        }
    }

    private fun plantRows(server: MockSmpServer, xs: IntRange, height: Int): List<BlockPos> {
        prepareRows(server, xs)
        for (x in xs) {
            for (y in 0 until height) {
                server.place(McBlocks.BAMBOO, BlockPos(x, 10 + y, 300))
                server.place(McBlocks.SUGAR_CANE, BlockPos(x, 10 + y, 302))
            }
        }
        return xs.flatMap { listOf(BlockPos(it, 10, 300), BlockPos(it, 10, 302)) }
    }

    private fun isCrop(state: BlockState) = state.`is`(Blocks.BAMBOO) || state.`is`(Blocks.SUGAR_CANE)

    private fun blockAt(server: MockSmpServer, pos: BlockPos) =
        if (server.world.getBlockState(pos).`is`(Blocks.BAMBOO)) {
            McBlocks.BAMBOO.defaultBlockState()
        } else {
            McBlocks.SUGAR_CANE.defaultBlockState()
        }

    private fun crops(server: MockSmpServer): List<BlockPos> = (-14..14)
        .flatMap { x -> (-14..14).map { z -> HOME.offset(x, 0, z) } }
        .filter { isCrop(server.world.getBlockState(it)) }

    @Test
    fun `sells the harvest in the menu that sells on closing`() {
        val server = MockSmpServer(startingBalance = 200.0).livingAt(HOME)
        server.multipliers["crops"] = 2.0
        server.sellQuotes += SellQuote(Items.BAMBOO, 15.0, "crops")
        for (x in 302..305) {
            server.place(McBlocks.DIRT, BlockPos(x, 9, 300))
            server.place(McBlocks.BAMBOO, BlockPos(x, 10, 300), BlockPos(x, 11, 300))
        }
        val economy = EconomyOptions(sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2))
        val smp = smpOf(server.senses, Options(economy = economy))
        server.runFor(smp, 240)

        assertTrue(smp.done("Farming") >= 4, "cut ${smp.done("Farming")} stalks")
        assertTrue(smp.count(Stat.ITEMS_SOLD) >= 8, "sold ${smp.count(Stat.ITEMS_SOLD)}")
        assertTrue(server.sellRevenue >= 240.0, "sold for ${server.sellRevenue}")
        assertEquals(0, server.combatTagViolations)
    }

    @Test
    fun `empties its smoker, fuels it and completes the kit`() {
        val dried = BlockPos(302, 10, 300)
        val smoker = BlockPos(302, 12, 300)
        val vault = BlockPos(299, 10, 300)
        val server = MockSmpServer(startingBalance = 4_000.0).livingAt(HOME)
        server.place(McBlocks.HOPPER, BlockPos(302, 11, 300))
        server.place(McBlocks.SMOKER, smoker)
        server.placeChest(dried, mcStack(Items.DRIED_KELP, 24))
        val furnace = server.menus.furnaceState()
        furnace.stationPos = smoker
        furnace.setSlot(0, mcStack(Items.KELP, 6))
        server.giveItem(Items.COAL, 8)
        storeKit(server, vault)

        val kit = KitOptions()
        val options = Options(
            economy = quickEconomy(),
            farm = FarmOptions(range = 8.0, dryKelp = false),
            restock = RestockOptions.NONE,
            kit = kit,
        )
        val smp = smpOf(server.senses, options, StashState(home = HOME, chest = vault))
        server.runFor(smp, 180)

        assertEquals(emptyMap(), kit.missing(server.agent.body.player))
        assertTrue(smp.count(Stat.KIT_RESTORED) >= 36, "fetched ${smp.count(Stat.KIT_RESTORED)}")
        assertTrue(smp.count(Stat.KIT_BOUGHT) >= 16, "bought ${smp.count(Stat.KIT_BOUGHT)}")
        assertTrue(smp.done("ServicingSmelter") >= 24, "moved ${smp.done("ServicingSmelter")}")
        assertEquals(0, server.storedIn(dried))
        assertFalse(furnace.getSlot(1).isEmpty, "the smoker has no fuel")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `loads a smelter only with what it smelts`() {
        val server = MockSmpServer().livingAt(HOME)
        server.place(McBlocks.SMOKER, BlockPos(302, 10, 300))
        server.giveItem(Items.COAL, 8)
        server.giveItem(Items.POTATO, 16)
        val options = Options(farm = FarmOptions(range = 8.0), restock = RestockOptions.NONE)
        server.runFor(smpOf(server.senses, options, StashState(home = HOME)), 120)

        assertEquals(16, server.carried(Items.POTATO), "the smoker got potatoes it has no recipe for")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `plants on every ground the game lets a crop stand on`() {
        fun planted(soil: McBlock): Int {
            val server = MockSmpServer().livingAt(HOME)
            for (x in 302..305) {
                server.place(soil, BlockPos(x, 9, 302))
                server.place(McBlocks.WATER, BlockPos(x, 9, 303))
                server.place(McBlocks.COBBLESTONE, BlockPos(x, 10, 303))
            }
            server.place(McBlocks.SUGAR_CANE, BlockPos(302, 10, 302))
            server.giveItem(Items.SUGAR_CANE, 3)
            val farm = FarmOptions(range = 8.0, dryKelp = false, expandFarm = true, expandReserve = 0)
            val options = Options(farm = farm, restock = RestockOptions.NONE)
            server.runFor(smpOf(server.senses, options, StashState(home = HOME)), 160)
            return crops(server).count { it.z == 302 } - 1
        }
        assertTrue(planted(McBlocks.ROOTED_DIRT) > 0, "left rooted dirt empty")
        assertEquals(0, planted(McBlocks.STONE))
    }

    private fun storeKit(server: MockSmpServer, vault: BlockPos) {
        val armor = listOf(
            Items.DIAMOND_HELMET,
            Items.DIAMOND_CHESTPLATE,
            Items.DIAMOND_LEGGINGS,
            Items.DIAMOND_BOOTS,
        )
        val stored = armor + List(2) { Items.TOTEM_OF_UNDYING }
        stored.forEachIndexed { slot, item -> server.enderChest[slot] = mcStack(item) }
        server.placeChest(vault, mcStack(Items.OBSIDIAN, 10), mcStack(Items.BREAD, 20))
        server.listings += listOf(
            shopOffer("apples", Items.GOLDEN_APPLE, 4, 200.0),
            shopOffer("pearls", Items.ENDER_PEARL, 4, 160.0),
            shopOffer("rockets", Items.FIREWORK_ROCKET, 8, 120.0),
        )
    }

    @Test
    fun `finds what the Nether and the End have to gather`() {
        val server = MockSmpServer()
        val session = Session(server.agent, server.senses, SmpConfig())
        val level = server.agent.body.level
        server.dimensionId = Level.NETHER
        server.place(McBlocks.NETHER_QUARTZ_ORE, BlockPos(303, 10, 300))
        server.place(McBlocks.NETHER_GOLD_ORE, BlockPos(304, 10, 300))
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(306.5, 10.0, 300.5, 0f, 0f) })
        assertEquals(
            setOf(DimensionResource.NETHER_QUARTZ, DimensionResource.NETHER_GOLD, DimensionResource.NETHER_BLAZE),
            level.findResources(HOME, 12.0).map { it.resource }.toSet(),
        )
        assertEquals(listOf<MenuButton>(MenuButton.ByName("Nether")), session.randomTeleport(Level.NETHER)?.menu)

        server.dimensionId = Level.END
        server.place(McBlocks.CHORUS_FLOWER, BlockPos(302, 11, 302))
        assertTrue(level.findResources(HOME, 12.0).any { it.resource == DimensionResource.END_CHORUS })
        assertEquals(DimensionResource.END_CHORUS, session.bestResource(Level.END))
    }
}
