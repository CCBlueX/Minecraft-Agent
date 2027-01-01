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

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.bukkit.SmpHostConfig
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.AnvilOptions
import net.ccbluex.agent.skills.games.smp.AnvilUpgrade
import net.ccbluex.agent.skills.games.smp.BrewOptions
import net.ccbluex.agent.skills.games.smp.BrewSupply
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmRanker
import net.ccbluex.agent.skills.games.smp.FarmSourceKind
import net.ccbluex.agent.skills.games.smp.FarmYieldReport
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.games.smp.VillagerOptions
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueSample
import net.ccbluex.agent.skills.market.FairValueSnapshot
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PartyMarketLedgerSnapshot
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.TrackedAuction
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies [SmpHost] server-side lifecycle persistence (attach, chat events, despawn checkpoint, `.bak` corruption
 * recovery on respawn, and restart restoration) plus [PartyMarketLedger] and [FarmRanker] on Paper 26.4.1.
 *
 * @agent gemini-4-neon
 */
class SmpPaperHostLifecycleTest {

    @Test
    fun `SmpHost persists across despawn, self-heals bak on respawn and restores across restart`(@TempDir dir: File) {
        val ledger = PartyMarketLedger()
        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 100), ledger)
        val commands = ArrayList<String>()
        val profile = LevelSenses.Profile(
            ownName = "PaperHostTrader",
            commands = Commands(utility = UtilityCommands(enderChest = "/ec")),
            party = PartyOptions(role = Role.TRADER, trustedTeammates = setOf("PaperHostFarmer")),
        )
        val initialStash = StashState(
            home = BlockPos(200, 12, 200),
            chest = BlockPos(201, 12, 200),
            isSealed = true,
            stashedItems = 14,
            dimensionId = Level.OVERWORLD,
        )
        val managed = host.attachSession(
            name = "PaperHostTrader",
            level = StubLevel(Level.OVERWORLD),
            profile = profile,
            commandSink = Consumer(commands::add),
            restock = RestockOptions(enabled = false),
            initialStash = initialStash,
        )
        assertTrue(ledger.isPartySeller("PaperHostTrader"))

        // Save two generations so .bak holds valid prior state
        val snap1 = managed.smp.snapshot().copy(
            auctions = AuctionBookSnapshot(
                activeListings = listOf(TrackedAuction("host-ah-1", Items.DIAMOND, 4, 1_600.0, 120L)),
            ),
            savedAtTicks = 120L,
        )
        managed.smp.restore(snap1)
        assertTrue(host.onBodyDespawned("PaperHostTrader"))
        managed.smp.restore(snap1.copy(savedAtTicks = 220L))
        assertTrue(host.onBodyDespawned("PaperHostTrader"))
        assertTrue(managed.store.backupFile.isFile)

        // Corrupt primary snapshot before chunk reload / respawn -> SmpHost must recover from .bak
        managed.store.file.writeText("{corrupt-restart")
        val respawned = assertNotNull(host.onBodyRespawned("PaperHostTrader", StubLevel(Level.OVERWORLD)))
        assertEquals(1, respawned.store.backupRecoveries)
        assertNotNull(SmpSnapshotCodec.load(respawned.store.file), "primary snapshot self-healed")
        assertEquals(1, respawned.smp.snapshot().auctions.activeListings.size)
        assertEquals(BlockPos(201, 12, 200), respawned.smp.stashIn(Level.OVERWORLD)?.chest)

        // Server shutdown saveAll + fresh SmpHost restart
        assertEquals(1, host.saveAll())
        host.close()
        val restartedHost = SmpHost(dir, ledger = PartyMarketLedger())
        val restored = restartedHost.attachSession(
            name = "PaperHostTrader",
            level = StubLevel(Level.OVERWORLD),
            profile = profile,
            commandSink = Consumer {},
            restock = RestockOptions(enabled = false),
        )
        assertEquals(1, restored.restoreCount)
        assertEquals(1, restored.smp.snapshot().auctions.activeListings.size)
        assertEquals(Role.TRADER, restored.smp.snapshot().party.role)
    }

    @Test
    fun `FarmRanker shifts dynamically to spawner grinder when mob drop prices surge`() {
        val economy = object : Economy {
            override val balance: Double = 2_000.0
            override val sellQuotes: List<SellQuote> = listOf(
                SellQuote(Items.BAMBOO, 8.0, "crops"),
                SellQuote(Item.of("bone"), 95.0, "mobs"),
            )
            override fun sellMultiplier(category: String): Double = if (category == "mobs") 2.0 else 1.0
        }
        val ranker = FarmRanker()
        val best = ranker.bestAvailable(
            listOf(FarmSourceKind.CROP_FARM, FarmSourceKind.SPAWNER_GRINDER),
            economy,
        )
        assertEquals(FarmSourceKind.SPAWNER_GRINDER, best)

        val ledger = PartyMarketLedger()
        ledger.registerMember("BotA")
        assertEquals(
            700.0,
            ledger.availableTeamBudgetFor("BotA", Items.DIAMOND, 2_000.0, 200.0, ExposureLimits(0.35, 0.75, 0.15)),
            1e-6,
        )
    }

    @Test
    fun `SmpHost multi-bot crash stress heals v3 snapshots and shared ledger`(@TempDir dir: File) {
        val ledger = PartyMarketLedger()
        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 100), ledger)
        val roles = listOf(
            "StressFarmer" to Role.FARMER,
            "StressTrader" to Role.TRADER,
            "StressWatcher" to Role.WATCHER,
        )
        seedMultiBotHost(host, ledger, roles)
        assertEquals(3, host.saveAll())
        assertEquals(3, host.saveAll())
        val ledgerStore = assertNotNull(host.ledgerStore)
        assertTrue(ledgerStore.backupFile.isFile)
        host.close()

        // Simulate abrupt server crash truncating primary ledger JSON and one bot's primary v3 snapshot
        ledgerStore.file.writeText("{corrupt-crash")
        host.snapshotFileFor("StressTrader").writeText("{corrupt-trader")

        val recoveredLedger = PartyMarketLedger()
        val restartedHost = SmpHost(dir, ledger = recoveredLedger)
        assertEquals(1, assertNotNull(restartedHost.ledgerStore).backupRecoveries)
        assertNotNull(PartyMarketLedgerStore.decode(ledgerStore.file.readText()), "primary ledger self-healed")
        assertEquals(5, recoveredLedger.duplicateBidsPrevented)
        assertTrue(recoveredLedger.isPartySeller("StressTrader"))
        assertNotNull(recoveredLedger.fairValue.estimate(Items.DIAMOND))

        for ((name, role) in roles) {
            val restored = restartedHost.attachSession(
                name = name,
                level = StubLevel(Level.OVERWORLD),
                profile = LevelSenses.Profile(name, party = PartyOptions(role = role)),
                commandSink = Consumer {},
                restock = RestockOptions(enabled = false),
            )
            assertEquals(1, restored.restoreCount)
            assertNotNull(restored.smp.farmYieldReport(FarmSourceKind.SPAWNER_GRINDER), "v3 farmYields preserved")
        }
        assertEquals(1, assertNotNull(restartedHost.get("StressTrader")).store.backupRecoveries)
        restartedHost.close()
    }

    @Test
    fun `SmpHost fluent full-stack config attaches brewing, villager hall, anvil, fair value and party`(
        @TempDir dir: File,
    ) {
        val ledger = PartyMarketLedger()
        val host = SmpHost(dir, SnapshotCheckpointOptions(intervalTicks = 200), ledger)
            .withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
            .withBrewing(BrewOptions(enabled = true, minPerTarget = 2))
            .withVillagerHall(VillagerOptions(enabled = true, maxTradesPerPass = 12))
            .withAnvilUpgrade(AnvilOptions(enabled = true, maxLevelCost = 25))
            .withParty(PartyOptions(role = Role.FARMER, trustedTeammates = setOf("PaperMate")))

        val config = SmpHostConfig.builder()
            .withRestock(RestockOptions(enabled = false))
            .withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
            .withBrewing(BrewOptions(enabled = true, minPerTarget = 3))
            .withVillagerHall(VillagerOptions(enabled = true, maxEmeraldCost = 20))
            .withAnvilUpgrade(AnvilOptions(enabled = true, maxLevelCost = 28))
            .withParty(PartyOptions(role = Role.TRADER, trustedTeammates = setOf("PaperAlly")))
            .withInitialStash(StashState(BlockPos(90, 64, 90), BlockPos(91, 64, 90), isSealed = true))

        val managed = host.attachSession(
            name = "FullStackPaperBot",
            level = StubLevel(Level.OVERWORLD),
            profile = LevelSenses.Profile("FullStackPaperBot"),
            commandSink = Consumer {},
            config = config,
        )
        assertEquals(Role.TRADER, managed.smp.snapshot().party.role)
        assertTrue("PaperAlly" in managed.smp.snapshot().party.trustedTeammates)
        assertEquals(BlockPos(91, 64, 90), managed.smp.stashIn(Level.OVERWORLD)?.chest)
        assertEquals("minecraft:glass_bottle", BrewSupply.GLASS_BOTTLE.id)
        assertTrue(AnvilUpgrade.ANVIL_BLOCKS.isNotEmpty())
        assertEquals(1, host.saveAll())
        host.close()
    }

    private fun seedMultiBotHost(
        host: SmpHost,
        ledger: PartyMarketLedger,
        roles: List<Pair<String, Role>>,
    ) {
        val yields = listOf(FarmYieldReport(FarmSourceKind.SPAWNER_GRINDER, 2_400.0, 200L, 14_400.0))
        for ((name, role) in roles) {
            val entry = host.attachSession(
                name = name,
                level = StubLevel(Level.OVERWORLD),
                profile = LevelSenses.Profile(name, party = PartyOptions(role = role)),
                commandSink = Consumer {},
                restock = RestockOptions(enabled = false),
                initialStash = StashState(BlockPos(100, 64, 100), BlockPos(101, 64, 100), isSealed = true),
            )
            entry.smp.restore(entry.smp.snapshot().copy(savedAtTicks = 100L, farmYields = yields))
        }
        ledger.restore(
            PartyMarketLedgerSnapshot(
                members = roles.mapTo(HashSet()) { it.first },
                fairValues = listOf(
                    FairValueSnapshot(
                        Items.DIAMOND.id,
                        400.0,
                        listOf(
                            FairValueSample("a", 400.0, "S1", 10L),
                            FairValueSample("b", 410.0, "S2", 20L),
                            FairValueSample("c", 390.0, "S3", 30L),
                        ),
                        30L,
                    ),
                ),
                duplicateBidsPrevented = 5,
            ),
        )
    }

    private class StubLevel(private val dim: String) : Level {
        override val minY: Int = -64
        override val height: Int = 384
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
        override fun dimension(): String = dim
        override fun hasCeiling(): Boolean = dim == Level.NETHER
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
}
