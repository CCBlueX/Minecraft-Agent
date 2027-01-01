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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.MarketSnapshot
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.PartySnapshot
import net.ccbluex.agent.skills.games.smp.PortalSafety
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ServerEvent
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.StashSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.TeleportCommands
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
import net.ccbluex.agent.skills.market.FairValueSample
import net.ccbluex.agent.skills.market.FairValueSnapshot
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.PartialOrderProgress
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
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies [SmpSnapshotCodec] disk persistence, multi-dimension [StashSnapshot] isolation, [PortalSafety] RTP
 * routing and [LevelSenses] Kotlin interop directly on the Paper module classpath alongside `common`.
 *
 * @agent gemini-4-neon
 */
class SmpPaperInteropTest {

    @Test
    fun `SmpSnapshotCodec atomic save and load round-trip multi-dimension state on Paper`(@TempDir dir: File) {
        val overworld = StashState(
            home = BlockPos(300, 12, 300),
            chest = BlockPos(301, 12, 300),
            isSealed = true,
            stashedItems = 42,
            sealPos = BlockPos(300, 14, 300),
            dimensionId = Level.OVERWORLD,
        )
        val nether = StashState(
            home = BlockPos(40, 64, 40),
            chest = BlockPos(41, 64, 40),
            isSealed = true,
            stashedItems = 16,
            sealPos = BlockPos(40, 66, 40),
            dimensionId = Level.NETHER,
        )
        val original = sampleSnapshot(overworld, nether)

        val file = File(dir, "paper-smp-snapshot.json")
        SmpSnapshotCodec.save(file, original)
        assertTrue(file.isFile, "snapshot file written")
        assertNull(dir.listFiles()?.firstOrNull { it.name.endsWith(".tmp") }, "atomic move left no .tmp file")

        val decoded = assertNotNull(SmpSnapshotCodec.load(file))
        assertEquals(original, decoded)
        assertEquals(overworld, decoded.stash.stashFor(Level.OVERWORLD))
        assertEquals(nether, decoded.stash.stashFor(Level.NETHER))
        assertNull(SmpSnapshotCodec.decode("{not-json"))
        assertNull(SmpSnapshotCodec.decode("""{"schemaVersion": 999}"""))
    }

    private fun sampleSnapshot(overworld: StashState, nether: StashState): SmpSnapshot = SmpSnapshot(
        stash = StashSnapshot(
            stash = overworld,
            serverHome = overworld.home,
            baseBuilt = true,
            compromisedLocations = setOf(BlockPos(10, 10, 10)),
            dimensionId = Level.OVERWORLD,
            dimensionStashes = mapOf(Level.OVERWORLD to overworld, Level.NETHER to nether),
        ),
        auctions = AuctionBookSnapshot(
            activeListings = listOf(TrackedAuction("own-ah-1", Items.DIAMOND, 4, 1_500.0, 100L)),
            orders = listOf(PartialOrderProgress("ord-1", Items.DRIED_KELP_BLOCK, 240.0, 192, 64)),
            realizedProfit = 4_200.0,
            totalSales = 3,
        ),
        market = MarketSnapshot(
            fairValues = listOf(
                FairValueSnapshot(
                    itemId = Items.DIAMOND.id,
                    ewma = 395.0,
                    samples = listOf(FairValueSample("ah-1", 400.0, "SellerA", 80L)),
                    ewmaUpdatedTick = 80L,
                ),
            ),
            liveBalance = 9_500.0,
            categoryMultipliers = mapOf("crops" to 2.0),
        ),
        party = PartySnapshot(
            role = Role.TRADER,
            trustedTeammates = setOf("PaperAlly"),
            sharedChest = BlockPos(302, 12, 300),
        ),
        savedAtTicks = 500L,
    )

    @Test
    fun `LevelSenses event ingestion and PortalSafety rtp routing work on Paper`() {
        val commands = ArrayList<String>()
        val profile = LevelSenses.Profile(
            ownName = "PaperBot",
            commands = Commands(
                teleport = TeleportCommands(
                    randomTeleport = "/rtp",
                    randomTeleportMenu = listOf(MenuButton.ByName("Overworld")),
                    dimensionRandomTeleport = mapOf(Level.NETHER to listOf(MenuButton.ByName("Nether Wild"))),
                ),
            ),
            party = PartyOptions(role = Role.GENERAL, trustedTeammates = setOf("PaperAlly")),
        )
        val senses = LevelSenses(StubPaperLevel(Level.NETHER), profile, Consumer(commands::add))
        val rtp = assertNotNull(PortalSafety.dimensionRtpPlan(senses, Level.NETHER))
        assertEquals("/rtp", rtp.command)
        assertEquals(listOf(MenuButton.ByName("Nether Wild")), rtp.menuSteps)
        val smp = senses.createGameMode()
        assertEquals("SMP", smp.name)
        val board = smp.onScoreboard(listOf("§eBalance: §a$15.5K", "§bCrops Multiplier: §a2.5x"))
        assertEquals(listOf(ServerEvent.BalanceUpdated(15_500.0), ServerEvent.MultiplierUpdated("crops", 2.5)), board)
        assertEquals(listOf(ServerEvent.CombatTagUpdated(100)), smp.onActionBar("§cCombat Timer: 5s"))
    }

    private class StubPaperLevel(private val dim: String) : Level {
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
