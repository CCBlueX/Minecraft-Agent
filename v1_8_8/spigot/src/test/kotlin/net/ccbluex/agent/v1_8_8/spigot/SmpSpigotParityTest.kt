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
import net.ccbluex.agent.bukkit.SmpHostConfig
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.AnvilOptions
import net.ccbluex.agent.skills.games.smp.AnvilUpgrade
import net.ccbluex.agent.skills.games.smp.BrewOptions
import net.ccbluex.agent.skills.games.smp.FarmGrinder
import net.ccbluex.agent.skills.games.smp.FarmRanker
import net.ccbluex.agent.skills.games.smp.FarmSourceKind
import net.ccbluex.agent.skills.games.smp.FarmYieldReport
import net.ccbluex.agent.skills.games.smp.KitCrafting
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.PartySnapshot
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SmpBrewing
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StashSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.VillagerOptions
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ChainArbitrage
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MarketExposure
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment as AgentEnchantment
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

    @Test
    fun `SmpHost lifecycle, PartyMarketLedger, Looting StackView and FarmRanker work on 1_8_8`(@TempDir dir: File) {
        val sword = McItemStack(McItems.DIAMOND_SWORD, 1).apply { addEnchantment(Enchantment.LOOT_BONUS_MOBS, 3) }
        assertEquals(3, StackView.of(sword).getEnchantmentLevel(FarmGrinder.LOOTING))

        val ledger = PartyMarketLedger()
        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 100), ledger)
        val profile = LevelSenses.Profile(
            ownName = "LegacySpigotBot",
            party = PartyOptions(role = Role.TRADER, trustedTeammates = setOf("LegacyFarmer")),
        )
        val stash = StashState(BlockPos(80, 64, 80), BlockPos(81, 64, 80), isSealed = true)
        val entry = host.attachSession(
            name = "LegacySpigotBot",
            level = LegacyStubLevel(),
            profile = profile,
            commandSink = Consumer {},
            restock = RestockOptions(enabled = false),
            initialStash = stash,
        )
        assertTrue(ledger.tryClaimListing("legacy-ah-1", "LegacySpigotBot", 10L))
        assertFalse(ledger.tryClaimListing("legacy-ah-1", "LegacyFarmer", 15L))
        assertTrue(host.onBodyDespawned("LegacySpigotBot"))
        entry.smp.restore(entry.smp.snapshot().copy(savedAtTicks = 120L))
        assertTrue(host.onBodyDespawned("LegacySpigotBot"))
        entry.store.file.writeText("{corrupt")
        val respawned = assertNotNull(host.onBodyRespawned("LegacySpigotBot", LegacyStubLevel()))
        assertEquals(1, respawned.store.backupRecoveries)
        assertEquals(BlockPos(81, 64, 80), respawned.smp.stashIn(Level.OVERWORLD)?.chest)

        val ranker = FarmRanker()
        ranker.record(FarmSourceKind.CROP_FARM, 150.0, 200L)
        ranker.record(FarmSourceKind.SPAWNER_GRINDER, 800.0, 200L)
        assertEquals(
            FarmSourceKind.SPAWNER_GRINDER,
            ranker.bestAvailable(listOf(FarmSourceKind.CROP_FARM, FarmSourceKind.SPAWNER_GRINDER)),
        )
        host.close()
    }

    @Test
    fun `1_8_8 SmpHost persists schema v3 farm yields and PartyMarketLedgerStore across crash`(@TempDir dir: File) {
        val ledger = PartyMarketLedger()
        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 100), ledger)
        val entry = host.attachSession(
            name = "LegacyStressBot",
            level = LegacyStubLevel(),
            profile = LevelSenses.Profile("LegacyStressBot", party = PartyOptions(role = Role.TRADER)),
            commandSink = Consumer {},
            restock = RestockOptions(enabled = false),
            initialStash = StashState(BlockPos(50, 64, 50), BlockPos(51, 64, 50), isSealed = true),
        )
        assertTrue(ledger.tryClaimListing("legacy-race", "LegacyStressBot", 10L))
        assertFalse(ledger.tryClaimListing("legacy-race", "LegacyMate", 15L))
        val yields = listOf(FarmYieldReport(FarmSourceKind.SPAWNER_GRINDER, 1_500.0, 200L, 9_000.0))
        entry.smp.restore(entry.smp.snapshot().copy(savedAtTicks = 100L, farmYields = yields))
        assertEquals(1, host.saveAll())
        assertEquals(1, host.saveAll())
        val ledgerFile = assertNotNull(host.ledgerStore).file
        host.close()

        // Truncate primary files to simulate 1.8.8 server crash
        ledgerFile.writeText("{corrupt-1-8-ledger")
        host.snapshotFileFor("LegacyStressBot").writeText("{corrupt-1-8-bot")

        val restoredLedger = PartyMarketLedger()
        val restarted = SmpHost(dir, ledger = restoredLedger)
        assertEquals(1, assertNotNull(restarted.ledgerStore).backupRecoveries)
        assertNotNull(PartyMarketLedgerStore.decode(ledgerFile.readText()))
        assertEquals(1, restoredLedger.duplicateBidsPrevented)
        assertTrue(restoredLedger.isPartySeller("LegacyStressBot"))

        val reloaded = restarted.attachSession(
            name = "LegacyStressBot",
            level = LegacyStubLevel(),
            profile = LevelSenses.Profile("LegacyStressBot", party = PartyOptions(role = Role.TRADER)),
            commandSink = Consumer {},
            restock = RestockOptions(enabled = false),
        )
        assertEquals(1, reloaded.store.backupRecoveries)
        assertNotNull(SmpSnapshotCodec.load(reloaded.store.file))
        assertNotNull(reloaded.smp.farmYieldReport(FarmSourceKind.SPAWNER_GRINDER))
        assertTrue(BrewOptions(enabled = true).enabled)
        assertEquals("minecraft:gunpowder", KitCrafting.GUNPOWDER.id)
        restarted.close()
    }

    @Test
    fun `1_8_8 StackView storedEnchantments, legacy 4-slot brewing and fluent SmpHostConfig work`(@TempDir dir: File) {
        val rawBook = McItemStack(McItems.ENCHANTED_BOOK, 1).apply {
            val stored = NBTTagList().apply {
                add(NBTTagCompound().apply { setShort("id", 0); setShort("lvl", 4) }) // Protection IV
                add(NBTTagCompound().apply { setShort("id", 16); setShort("lvl", 5) }) // Sharpness V
            }
            tag = NBTTagCompound().apply { set("StoredEnchantments", stored) }
        }
        val bookView = StackView.of(rawBook)
        assertEquals(4, bookView.storedEnchantments[AgentEnchantment.of("protection")])
        assertEquals(5, bookView.storedEnchantments[AgentEnchantment.of("sharpness")])

        val swordView = StackView.of(McItemStack(McItems.DIAMOND_SWORD, 1))
        val chestView = StackView.of(McItemStack(McItems.DIAMOND_CHESTPLATE, 1))
        assertTrue(AnvilUpgrade.isBookCompatibleWith(swordView, AgentEnchantment.of("sharpness")))
        assertFalse(AnvilUpgrade.isBookCompatibleWith(swordView, AgentEnchantment.of("protection")))
        assertTrue(AnvilUpgrade.isBookCompatibleWith(chestView, AgentEnchantment.of("protection")))

        val legacyLevel = LegacyStubLevel()
        assertTrue(SmpBrewing.isLegacyBrewing(legacyLevel), "1.8.8 level reports 4-slot fuel-free brewing")

        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 200), PartyMarketLedger())
            .withBrewing(BrewOptions(enabled = true))
            .withVillagerHall(VillagerOptions(enabled = true))
            .withAnvilUpgrade(AnvilOptions(enabled = true))
        val config = SmpHostConfig.builder()
            .withRestock(RestockOptions(enabled = false))
            .withBrewing(BrewOptions(enabled = true))
            .withVillagerHall(VillagerOptions(enabled = true))
            .withAnvilUpgrade(AnvilOptions(enabled = true))
            .withParty(PartyOptions(role = Role.TRADER, trustedTeammates = setOf("LegacyMate")))
            .withInitialStash(StashState(BlockPos(40, 64, 40), BlockPos(41, 64, 40), isSealed = true))
        val attached = host.attachSession(
            name = "LegacyFluentBot",
            level = legacyLevel,
            profile = LevelSenses.Profile("LegacyFluentBot"),
            commandSink = Consumer {},
            config = config,
        )
        assertEquals(Role.TRADER, attached.smp.snapshot().party.role)
        assertEquals(BlockPos(41, 64, 40), attached.smp.stashIn(Level.OVERWORLD)?.chest)
        assertEquals(1, host.saveAll())
        host.close()
    }

    private class LegacyStubLevel : Level {
        override val mechanics: Mechanics = Mechanics.V1_8
        override val minY: Int = 0
        override val height: Int = 256
        override fun getBlockState(pos: BlockPos): BlockState = error("unused")
        override fun getBlockEntity(pos: BlockPos): BlockEntityType? = null
        override fun getFluidState(pos: BlockPos) = error("unused")
        override fun players(): List<Player> = emptyList()
        override fun getEntity(id: Int): Entity? = null
        override fun getEntities(except: Entity?, area: AABB, predicate: (Entity) -> Boolean): List<Entity> =
            emptyList()
        override fun <T : Entity> getEntitiesOfClass(
            type: Class<T>,
            area: AABB,
            predicate: (T) -> Boolean,
        ): List<T> = emptyList()
        override val worldBorder: WorldBorder = object : WorldBorder {
            override val minX: Double = -1000.0
            override val minZ: Double = -1000.0
            override val maxX: Double = 1000.0
            override val maxZ: Double = 1000.0
            override val isShrinking: Boolean = false
        }
        override fun dimension(): String = Level.OVERWORLD
        override fun hasCeiling(): Boolean = false
        override fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = false
        override fun getHeight(heightmap: Heightmap, x: Int, z: Int): Int = 64
        override val isDarkOutside: Boolean = false
        override val isBrightOutside: Boolean = true
        override val dayTime: Long = 1000L
        override fun getBlockCollisions(entity: Entity?, box: AABB): Iterable<VoxelShape> = emptyList()
        override fun blockEntities(chunkX: Int, chunkZ: Int, type: BlockEntityType): List<BlockPos> = emptyList()
        override fun findBlocks(
            chunkX: Int,
            chunkZ: Int,
            minY: Int,
            maxY: Int,
            test: (BlockState) -> Boolean,
        ): List<BlockPos> = emptyList()
        override fun signs(chunkX: Int, chunkZ: Int): Map<BlockPos, List<String>> = emptyMap()
        override val respawnPos: BlockPos = BlockPos(0, 64, 0)
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
            error("unused")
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
