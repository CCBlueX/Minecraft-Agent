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
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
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
import kotlin.test.assertTrue

/**
 * Verifies 3-role (`FARMER`, `TRADER`, `WATCHER`) multi-bot coordination on the Paper module classpath using
 * [LevelSenses] and crash-resilient [SmpSnapshotStore] checkpointing (despawn save, `.bak` corruption recovery and
 * team raid-alert propagation).
 *
 * @agent gemini-4-neon
 */
class SmpPaperMultiBotTest {

    @Test
    fun `three-role Paper party coordinates raid alerts, TPA filtering and bak snapshot recovery`(@TempDir dir: File) {
        val sharedChest = BlockPos(302, 12, 300)
        val roster = setOf("PaperFarmer", "PaperTrader", "PaperWatcher")
        val farmer = createPaperMember(dir, "PaperFarmer", Role.FARMER, roster, sharedChest)
        val trader = createPaperMember(dir, "PaperTrader", Role.TRADER, roster, sharedChest)
        val watcher = createPaperMember(dir, "PaperWatcher", Role.WATCHER, roster, sharedChest)

        // Seed trader active auction slot and persist two generations so .bak holds valid history
        val traderSnapV1 = trader.smp.snapshot().copy(
            auctions = AuctionBookSnapshot(
                activeListings = listOf(TrackedAuction("paper-ah-1", Items.DIAMOND, 4, 1_600.0, 100L)),
            ),
            savedAtTicks = 100L,
        )
        assertTrue(trader.store.save(traderSnapV1))
        val traderSnapV2 = traderSnapV1.copy(savedAtTicks = 200L)
        assertTrue(trader.store.save(traderSnapV2))
        assertTrue(trader.store.backupFile.isFile, "rotated previous valid checkpoint into .bak")

        // Simulate Watcher raid callout propagated via team chat to Farmer and Trader
        val raidMsg = "§c[Team] Raid alert: RaiderX near 300, 12, 300!"
        val farmerEvents = farmer.senses.onChat(raidMsg)
        val traderEvents = trader.senses.onChat(raidMsg)
        assertTrue(farmerEvents.isNotEmpty() && traderEvents.isNotEmpty(), "team raid alerts parsed on Paper")

        // Simulate untrusted TPA probe vs trusted teammate TPA on Farmer
        farmer.senses.onChat("§cStrangerProbe has requested that you teleport to them.")
        assertEquals(false, farmer.senses.pendingTeleportRequest?.isTeammate)
        farmer.senses.onChat("§aPaperTrader has requested to teleport to you.")
        assertEquals(true, farmer.senses.pendingTeleportRequest?.isTeammate)

        // Simulate Paper despawn checkpoint save across all 3 bots, then corrupt Trader's primary file
        assertTrue(farmer.smp.saveSnapshot())
        assertTrue(watcher.smp.saveSnapshot())
        trader.store.file.writeText("{corrupt-on-crash")

        // Simulate fresh Paper respawn restoring each bot from its store (.bak fallback heals Trader)
        val respawnedTrader = trader.senses.createGameMode(restock = RestockOptions(enabled = false))
        assertTrue(trader.store.restoreInto(respawnedTrader), "Trader recovered from .bak on respawn")
        assertEquals(1, trader.store.backupRecoveries)
        assertNotNull(SmpSnapshotCodec.load(trader.store.file), "primary file repaired after .bak fallback")
        assertEquals(1, respawnedTrader.snapshot().auctions.activeListings.size)
        assertEquals(Role.TRADER, respawnedTrader.snapshot().party.role)
        assertEquals(sharedChest, respawnedTrader.snapshot().party.sharedChest)
        assertEquals(Role.FARMER, assertNotNull(farmer.store.load()).party.role)
        assertEquals(Role.WATCHER, assertNotNull(watcher.store.load()).party.role)
    }

    private data class PaperBotRig(
        val senses: LevelSenses,
        val smp: Smp,
        val store: SmpSnapshotStore,
        val commands: MutableList<String>,
    )

    private fun createPaperMember(
        dir: File,
        name: String,
        role: Role,
        roster: Set<String>,
        sharedChest: BlockPos,
    ): PaperBotRig {
        val commands = ArrayList<String>()
        val profile = LevelSenses.Profile(
            ownName = name,
            commands = Commands(
                utility = UtilityCommands(
                    enderChest = "/ec",
                    acceptTeleport = "/tpaccept",
                    denyTeleport = "/tpdeny",
                    teamChat = "/tc {message}",
                ),
            ),
            party = PartyOptions(
                role = role,
                trustedTeammates = roster - name,
                sharedChest = sharedChest,
            ),
        )
        val senses = LevelSenses(MinimalPaperLevel(Level.OVERWORLD), profile, Consumer(commands::add))
        val store = SmpSnapshotStore(File(dir, "$name-smp.json"))
        val initialStash = StashState(
            home = BlockPos(300, 12, 300),
            chest = sharedChest,
            isSealed = true,
            dimensionId = Level.OVERWORLD,
        )
        val smp = senses.createGameMode(
            restock = RestockOptions(enabled = false),
            initialStash = initialStash,
        ).withSnapshotStore(store, SnapshotCheckpointOptions(intervalTicks = 100))
        return PaperBotRig(senses, smp, store, commands)
    }

    private class MinimalPaperLevel(private val dim: String) : Level {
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
