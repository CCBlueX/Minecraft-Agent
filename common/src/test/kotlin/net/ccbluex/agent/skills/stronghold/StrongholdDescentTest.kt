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

package net.ccbluex.agent.skills.stronghold

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction as AgentDirection
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.minecraft.core.Direction
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndPortalFrameBlock
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Benchmarks and tests for safe 2x1 stronghold descent, lava-safety checks, 3D stronghold corridor BFS, silverfish
 * spawner neutralization, and full portal room entry.
 *
 * @agent gemini-4-neon
 */
class StrongholdDescentTest {

    private val logger = LoggerFactory.getLogger("StrongholdDescentTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `digDownTwoByOne safely descends into stronghold stone bricks with zero fall damage`() {
        val world = TestWorld()
            .fill(-4, 0, -4, 6, 12, 4, Blocks.STONE.defaultBlockState())
            // Stronghold ceiling & corridor starting at y = 4
            .fill(-3, 2, -3, 5, 5, 3, Blocks.STONE_BRICKS.defaultBlockState())
            .fill(-2, 3, -2, 4, 4, 2, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 13, 0))
        harness.give(Items.IRON_PICKAXE, 1)

        val hit = harness.run(maxTicks = 1200) { digDownTwoByOne(targetY = 3, stopOnStronghold = true) }
        assertNotNull(hit, "2x1 dig-down should reach and detect stronghold stone bricks")
        assertTrue(StrongholdBlocks.isStrongholdBlock(world.getBlockState(hit)))
        assertEquals(0f, harness.fallDamageTaken, "safe 2x1 dig-down must take 0 fall damage")
        logger.info("BENCHMARK safe 2x1 dig-down (8 blocks to stronghold): {} ticks", harness.totalTicks)
    }

    @Test
    fun `digDownTwoByOne aborts safely instead of dropping into lava underneath`() {
        val world = TestWorld()
            .fill(-4, 0, -4, 4, 4, 4, Blocks.STONE.defaultBlockState())
            .fill(-2, 2, -2, 2, 2, 2, Blocks.LAVA.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 5, 0))
        harness.give(Items.IRON_PICKAXE, 1)

        val result = harness.run(maxTicks = 300) { digDownTwoByOne(targetY = 0, stopOnStronghold = false) }
        assertNull(result, "2x1 dig-down must abort when lava spans every adjacent column below")
        assertTrue(harness.mcPlayer.blockPosition().y >= 4, "player must stay safely above lava")
    }

    @Test
    fun `corridor BFS finds portal room, breaks silverfish spawner, fills frames, and enters The End`() {
        val world = TestWorld()
            .fill(-4, 0, -4, 34, 5, 10, Blocks.STONE_BRICKS.defaultBlockState())
            // Long stronghold hallway from x = 0..24, z = 0..2, y = 1..3
            .fill(-1, 1, -1, 24, 3, 2, Blocks.AIR.defaultBlockState())
            // Portal room at x = 24..32, z = -3..5, y = 1..4
            .fill(24, 1, -3, 32, 4, 5, Blocks.AIR.defaultBlockState())
        val portalCenter = BlockPos(28, 1, 1)
        val spawnerPos = BlockPos(24, 1, 1)
        world.set(spawnerPos.x, spawnerPos.y, spawnerPos.z, Blocks.SPAWNER.defaultBlockState())
        buildPortalRing(world, portalCenter)

        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.IRON_PICKAXE, 1)
        harness.give(Items.IRON_SWORD, 1)
        harness.give(Items.ENDER_EYE, 12)
        val fish = Silverfish(EntityTypes.SILVERFISH, harness.mcLevel).apply { setPos(23.5, 1.0, 1.0) }
        harness.registerSilverfish(fish)

        val entered = harness.run(maxTicks = 1600) { prepareAndEnterEndPortal(radius = 12) }
        assertTrue(entered, "should navigate corridor, break spawner, fill frames, and enter The End")
        assertTrue(world.getBlockState(spawnerPos).`is`(AgentBlocks.AIR), "portal room spawner should be broken")
        assertEquals(Level.END, harness.currentDimension)
        logger.info("BENCHMARK stronghold FiveCrossing DFS + spawner break + End entry: {} ticks", harness.totalTicks)
    }

    @Test
    fun `FiveCrossing weighted DFS prunes dead-end alcoves and takes forward priority branch to portal room`() {
        val world = TestWorld()
            .fill(-4, 0, -10, 38, 5, 12, Blocks.STONE_BRICKS.defaultBlockState())
            // Main forward corridor along +X from x = 0..28, z = 0..1
            .fill(-1, 1, 0, 28, 3, 1, Blocks.AIR.defaultBlockState())
            // Short dead-end alcoves branching north/south off the corridor (must be pruned)
            .fill(5, 1, -3, 6, 3, -1, Blocks.AIR.defaultBlockState())
            .fill(5, 1, 2, 6, 3, 4, Blocks.AIR.defaultBlockState())
            .fill(14, 1, -3, 15, 3, -1, Blocks.AIR.defaultBlockState())
            .fill(14, 1, 2, 15, 3, 4, Blocks.AIR.defaultBlockState())
            // Portal room at x = 28..36, z = -3..5
            .fill(28, 1, -3, 36, 4, 5, Blocks.AIR.defaultBlockState())
        buildPortalRing(world, BlockPos(32, 1, 1))

        val order = StrongholdNavigation.branchOrder(AgentDirection.EAST)
        assertEquals(FiveCrossingBranch.FORWARD, order.first().second)
        assertEquals(FiveCrossingBranch.LEFT_LOW, order[1].second)
        assertEquals(FiveCrossingBranch.RIGHT_HIGH, order.last().second)
        assertTrue(StrongholdNavigation.isDeadEnd(world, BlockPos(5, 1, 0), AgentDirection.NORTH))
        assertTrue(StrongholdNavigation.isDeadEnd(world, BlockPos(5, 1, 1), AgentDirection.SOUTH))

        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        val room = harness.run(maxTicks = 600) { searchStrongholdForPortalRoom(maxVisited = 24, stepSize = 5) }
        assertNotNull(room, "FiveCrossing weighted DFS should find the portal room down the forward corridor")
        assertTrue(
            harness.totalTicks < 160,
            "FiveCrossing DFS should skip dead ends and spot portal room in < 160t (got ${harness.totalTicks}t)",
        )
        logger.info("BENCHMARK FiveCrossing weighted DFS (dead-end pruning): {} ticks", harness.totalTicks)
    }

    private fun buildPortalRing(world: TestWorld, center: BlockPos) {
        val ring = listOf(
            center.offset(-1, 0, -2) to (Direction.SOUTH to true),
            center.offset(0, 0, -2) to (Direction.SOUTH to false),
            center.offset(1, 0, -2) to (Direction.SOUTH to false),
            center.offset(-1, 0, 2) to (Direction.NORTH to false),
            center.offset(0, 0, 2) to (Direction.NORTH to true),
            center.offset(1, 0, 2) to (Direction.NORTH to false),
            center.offset(-2, 0, -1) to (Direction.EAST to false),
            center.offset(-2, 0, 0) to (Direction.EAST to false),
            center.offset(-2, 0, 1) to (Direction.EAST to false),
            center.offset(2, 0, -1) to (Direction.WEST to false),
            center.offset(2, 0, 0) to (Direction.WEST to false),
            center.offset(2, 0, 1) to (Direction.WEST to false),
        )
        for ((pos, spec) in ring) {
            val state = Blocks.END_PORTAL_FRAME.defaultBlockState()
                .setValue(EndPortalFrameBlock.FACING, spec.first)
                .setValue(EndPortalFrameBlock.HAS_EYE, spec.second)
            world.set(pos.x, pos.y, pos.z, state)
        }
    }
}
