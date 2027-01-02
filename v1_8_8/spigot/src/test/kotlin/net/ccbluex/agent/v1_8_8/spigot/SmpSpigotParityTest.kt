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

import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.BasesSnapshot
import net.ccbluex.agent.skills.games.smp.FarmRanker
import net.ccbluex.agent.skills.games.smp.FarmSource
import net.ccbluex.agent.skills.games.smp.FarmYield
import net.ccbluex.agent.skills.games.smp.LOOTING
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.market.Arbitrage
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.Brewing
import net.ccbluex.agent.skills.stations.VillagerTrades
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.server.v1_8_R3.DispenserRegistry
import net.minecraft.server.v1_8_R3.Enchantment
import net.minecraft.server.v1_8_R3.NBTTagCompound
import net.minecraft.server.v1_8_R3.NBTTagList
import net.minecraft.server.v1_8_R3.NBTTagString
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.Consumer
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.Enchantment as AgentEnchantment
import net.minecraft.server.v1_8_R3.Item as McItem
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems

/**
 * What an SMP bot reads, decides and keeps on a 1.8.8 server.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpSpigotParityTest {
    private val stash = StashState(BlockPos(50, 64, 50), BlockPos(51, 64, 50), isSealed = true)

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    @Test
    fun `auction tooltips of 1_8_8 lead to the snipe and to paper made from cane`() {
        val offers = listOf(
            offer(McItems.DIAMOND, 1, "$400", "LegacyA"),
            offer(McItems.DIAMOND, 1, "$410", "LegacyB"),
            offer(McItems.DIAMOND, 1, "$390", "LegacyC"),
            offer(McItems.DIAMOND, 1, "$4,500", "LegacySpoof"),
            offer(McItems.DIAMOND, 2, "$420", "LegacyDeal"),
            offer(McItems.REEDS, 9, "$45", "LegacyFarmer"),
        )
        val economy = object : Economy {
            override val balance: Double = 2_000.0
            override val listings: List<Listing> = offers
            override val buyOrders: List<BuyOrder> = listOf(BuyOrder("paper", Items.PAPER, 20.0, remaining = 18))
        }
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        tracker.observe(offers, nowTicks = 100L)
        tracker.recordSale(Items.DIAMOND, nowTicks = 105L)
        val limits = ExposureLimits(maxItemRatio = 0.35, maxTotalRatio = 0.75, minVelocity = 0.15)
        val options = EconomyOptions(reserveBalance = 200.0, exposure = limits)

        val snipes = tracker.snipes(economy, options, nowTicks = 110L)
        assertEquals(listOf("LegacyDeal"), snipes.map { it.listing.seller })
        assertTrue(tracker.isOverpriced(offers.single { it.seller == "LegacySpoof" }))
        assertEquals(700.0, limits.budgetFor(Items.DIAMOND, 2_000.0, 200.0, emptyMap()), 1e-6)
        val deals = Arbitrage.find(economy, options)
        assertTrue(deals.any { it.plan.output == Items.PAPER && it.netProfit > 100.0 }, "$deals")
    }

    @Test
    fun `a broken file falls back to the save before`(@TempDir dir: File) {
        val file = SnapshotFile(SmpSnapshot::class.java, File(dir, "legacy.json"))
        val first = SmpSnapshot(bases = BasesSnapshot(mapOf(Level.OVERWORLD to stash)), ticks = 50L)
        for (snapshot in listOf(first, first.copy(ticks = 90L))) {
            file.save(snapshot)
            file.flush()
        }
        file.file.writeText("{corrupt")
        assertEquals(first, file.load().join())
    }

    @Test
    fun `enchantments of 1_8_8 reach the looting check and the anvil`() {
        val sword = McItemStack(McItems.DIAMOND_SWORD, 1).apply { addEnchantment(Enchantment.LOOT_BONUS_MOBS, 3) }
        assertEquals(3, StackView.of(sword).getEnchantmentLevel(LOOTING))

        val book = StackView.of(bookOf(PROTECTION_ID to 4, SHARPNESS_ID to 5))
        val protection = AgentEnchantment.of("protection")
        val sharpness = AgentEnchantment.of("sharpness")
        assertEquals(4, book.storedEnchantments[protection])
        assertEquals(5, book.storedEnchantments[sharpness])
        val blank = StackView.of(McItemStack(McItems.DIAMOND_SWORD, 1))
        val chestplate = StackView.of(McItemStack(McItems.DIAMOND_CHESTPLATE, 1))
        assertTrue(Anvil.isCompatible(blank, sharpness))
        assertFalse(Anvil.isCompatible(blank, protection))
        assertTrue(Anvil.isCompatible(chestplate, protection))
    }

    @Test
    fun `a bot and the ledger of its team come back after a crash that broke their files`(@TempDir dir: File) {
        val ledger = PartyMarketLedger()
        val config = configOf(ledger)
        val host = SmpHost(dir, config)
        val smp = host.play("LegacyBot", config.withStash(stash))
        val listing = Listing("legacy-race", ItemStack.EMPTY, 100.0, ListingSource.AUCTION)
        assertTrue(ledger.claim(listing, "LegacyBot", 10L))
        assertFalse(ledger.claim(listing, "LegacyMate", 15L))
        assertEquals(1, ledger.collisionsPrevented)

        val yields = mapOf(FarmSource.CROPS to FarmYield(150.0, 200L), FarmSource.SPAWNER to FarmYield(1_500.0, 200L))
        smp.restore(assertNotNull(smp.snapshot()).copy(farmYields = yields, ticks = 100L))
        repeat(2) {
            host.saveAll()
            flushSaves()
        }
        host.close()
        File(dir, "party-market-ledger.json").writeText("{corrupt-ledger")
        host.fileFor("LegacyBot").writeText("{corrupt-bot")

        val restoredLedger = PartyMarketLedger()
        val restarted = SmpHost(dir, configOf(restoredLedger))
        assertTrue(restoredLedger.isMember("LegacyBot"))
        val restored = assertNotNull(restarted.play("LegacyBot", restarted.config).snapshot())
        assertEquals(stash.chest, restored.bases.stashes[Level.OVERWORLD]?.chest)
        assertEquals(yields, restored.farmYields)
        val ranker = FarmRanker().apply { restore(restored.farmYields) }
        assertEquals(FarmSource.SPAWNER, ranker.best(listOf(FarmSource.CROPS, FarmSource.SPAWNER)))
        restarted.close()
    }

    @Test
    fun `a config of its own gives a bot its party, stash and stations`(@TempDir dir: File) {
        val hostConfig = configOf(PartyMarketLedger()).withStations(Brewing(), VillagerTrades(), Anvil())
        val own = hostConfig
            .withParty(PartyOptions(Role.TRADER, trustedTeammates = setOf("LegacyMate")))
            .withStash(stash)
        val host = SmpHost(dir, hostConfig)
        val smp = host.play("LegacyTrader", own)
        assertEquals(Role.TRADER, smp.config.party.role)
        assertEquals(stash.chest, smp.session?.stash?.chest)
        assertTrue(smp.config.tasks.map { it.name }.containsAll(listOf("Brewing", "VillagerTrades", "Anvil")))
        host.saveAll()
        host.close()
        assertTrue(host.fileFor("LegacyTrader").isFile)
    }

    private fun SmpHost.play(name: String, config: SmpConfig): Smp {
        val agent = stubAgent(name)
        return attach(name, agent.body.level, config, Consumer {}).begin(agent)
    }

    private fun configOf(ledger: PartyMarketLedger): SmpConfig =
        SmpConfig(Options(restock = RestockOptions.NONE)).withRole(Role.TRADER).withLedger(ledger)

    private fun offer(item: McItem, count: Int, price: String, seller: String): Listing {
        val lore = NBTTagList().apply {
            add(NBTTagString("§aPrice: §f$price"))
            add(NBTTagString("§7Seller: §e$seller"))
        }
        val display = NBTTagCompound().apply {
            setString("Name", "§bOffer of $seller")
            set("Lore", lore)
        }
        val raw = McItemStack(item, count).apply { tag = NBTTagCompound().apply { set("display", display) } }
        val stack = StackView.of(raw)
        val parsed = PriceParser.DEFAULT.parseTooltip(stack)
        return Listing(
            id = "legacy-$seller",
            stack = stack,
            price = assertNotNull(parsed.price),
            source = ListingSource.AUCTION,
            seller = parsed.seller.orEmpty(),
        )
    }

    private fun bookOf(vararg enchantments: Pair<Int, Int>): McItemStack {
        val stored = NBTTagList()
        for ((id, level) in enchantments) {
            stored.add(
                NBTTagCompound().apply {
                    setShort("id", id.toShort())
                    setShort("lvl", level.toShort())
                },
            )
        }
        return McItemStack(McItems.ENCHANTED_BOOK, 1).apply {
            tag = NBTTagCompound().apply { set("StoredEnchantments", stored) }
        }
    }

    private companion object {
        const val PROTECTION_ID = 0
        const val SHARPNESS_ID = 16
    }
}
