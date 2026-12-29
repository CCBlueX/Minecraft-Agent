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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.PartySnapshot
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore
import net.ccbluex.agent.skills.games.smp.StashSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ChainArbitrage
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MarketExposure
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Items
import net.minecraft.server.v1_8_R3.DispenserRegistry
import net.minecraft.server.v1_8_R3.NBTTagCompound
import net.minecraft.server.v1_8_R3.NBTTagList
import net.minecraft.server.v1_8_R3.NBTTagString
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.server.v1_8_R3.Item as McItem
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems

/**
 * Verifies 1.8.8 Spigot parity across tooltip-driven [FairValueTracker] velocity & spoof filtering,
 * [MarketExposure] concentration caps, [ChainArbitrage] planning and [SmpSnapshotStore] `.bak` recovery.
 *
 * @agent gemini-4-neon
 */
class SmpSpigotParityTest {

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    @Test
    fun `1_8_8 StackView auction tooltips feed FairValueTracker, MarketExposure and ChainArbitrage`() {
        val rawStacks = listOf(
            auctionStack(McItems.DIAMOND, 1, "§bFair A", "$400", "LegacyA"),
            auctionStack(McItems.DIAMOND, 1, "§bFair B", "$410", "LegacyB"),
            auctionStack(McItems.DIAMOND, 1, "§bFair C", "$390", "LegacyC"),
            auctionStack(McItems.DIAMOND, 1, "§cSpoof", "$4,500", "LegacySpoof"),
            auctionStack(McItems.DIAMOND, 2, "§aSnipe", "$420", "LegacyDeal"),
            auctionStack(McItems.REEDS, 9, "§aCheap Cane", "$45", "LegacyFarmer"),
        )
        val parsedListings = rawStacks.mapIndexed { idx, raw ->
            val view = StackView.of(raw)
            val parsed = PriceParser.parseTooltip(view)
            Listing(
                id = "spigot-$idx",
                stack = view,
                price = assertNotNull(parsed.price),
                source = ListingSource.AUCTION,
                seller = parsed.seller.orEmpty(),
            )
        }
        val economy = object : Economy {
            override val balance: Double = 2_000.0
            override val listings: List<Listing> = parsedListings
            override val buyOrders: List<BuyOrder> = listOf(
                BuyOrder("spigot-paper", Items.PAPER, unitPrice = 20.0, remaining = 18),
            )
        }
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        tracker.observeAll(parsedListings, nowTicks = 100L)
        tracker.recordFill(Items.DIAMOND, nowTicks = 105L)
        val limits = ExposureLimits(maxItemBankrollRatio = 0.35, maxTotalBankrollRatio = 0.75, minVelocityScore = 0.15)
        val snipes = tracker.bestSnipes(economy, reserveBalance = 200.0, nowTicks = 110L, exposure = limits)
        assertEquals(1, snipes.size)
        assertEquals("spigot-4", snipes.single().listing.id)
        assertTrue(tracker.isSpoofSpike(Items.DIAMOND, 4_500.0, nowTicks = 110L))
        assertEquals(700.0, MarketExposure.availableBudgetFor(Items.DIAMOND, 2_000.0, 200.0, emptyMap(), limits), 1e-6)

        val chains = ChainArbitrage.bestChainArbitrage(economy)
        assertTrue(chains.any { it.output == Items.PAPER && it.economics.expectedNetProfit > 100.0 })
    }

    @Test
    fun `SmpSnapshotStore atomic save and bak fallback work on 1_8_8 Spigot`(@TempDir dir: File) {
        val file = File(dir, "spigot-1-8.json")
        val store = SmpSnapshotStore(file)
        val owStash = StashState(
            home = BlockPos(100, 64, 100),
            chest = BlockPos(101, 64, 100),
            isSealed = true,
            stashedItems = 6,
            dimensionId = Level.OVERWORLD,
        )
        val v1 = SmpSnapshot(
            stash = StashSnapshot(owStash),
            party = PartySnapshot(role = Role.GENERAL, trustedTeammates = setOf("LegacyMate")),
            savedAtTicks = 50L,
        )
        assertTrue(store.save(v1))
        assertTrue(store.save(v1.copy(savedAtTicks = 90L)))
        file.writeText("{corrupt")
        val recovered = assertNotNull(store.load())
        assertEquals(1, store.backupRecoveries)
        assertEquals(50L, recovered.savedAtTicks)
        assertEquals(BlockPos(101, 64, 100), recovered.stash.stash.chest)
    }

    private fun auctionStack(
        item: McItem,
        count: Int,
        name: String,
        price: String,
        seller: String,
    ): McItemStack = McItemStack(item, count).apply {
        val display = NBTTagCompound().apply {
            setString("Name", name)
            set(
                "Lore",
                NBTTagList().apply {
                    add(NBTTagString("§aPrice: §f$price"))
                    add(NBTTagString("§7Seller: §e$seller"))
                },
            )
        }
        tag = NBTTagCompound().apply { set("display", display) }
    }
}
