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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.gather.fillWater
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.minecraft.world.item.Items
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * End-to-end single-bucket lava-pool Nether portal casting, ruined portal repair, water bucket filling, and portal
 * entry tests with measured tick counts.
 *
 * @agent gemini-4-neon
 */
class PortalCastingTest {

    private val logger = LoggerFactory.getLogger("PortalCastingTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private fun lavaPoolWorld(): TestWorld = TestWorld()
        .fill(-16, -2, -16, 16, 0, 16, McBlocks.STONE.defaultBlockState())
        // 4x4 surface lava pool (16 sources) sunk flush into the stone shore at y = 0
        .fill(4, 0, 3, 7, 0, 6, McBlocks.LAVA.defaultBlockState())

    @Test
    fun `casts and lights a 4x5 nether portal from a lava pool using one water bucket and enters the nether`() {
        val world = lavaPoolWorld()
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.WATER_BUCKET, 1)
        harness.give(Items.COBBLESTONE, 24)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.STONE_PICKAXE, 1)

        val result = harness.run(maxTicks = 1200) { castNetherPortal(radius = 20) }
        val castTicks = harness.totalTicks
        val lit = assertIs<PortalResult.Lit>(result, "portal cast failed: $result")

        assertTrue(lit.site.isFrameComplete(world), "all 10 frame blocks should be obsidian")
        assertTrue(lit.site.isLit(world), "portal interior should be lit with nether_portal")
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.WATER_BUCKET), "water bucket should be recovered")
        val remainingLava = PortalFrames.lavaSources(world, BlockPos(5, 0, 4), radius = 6, depth = 2).size
        assertTrue(remainingLava >= 2, "unused lava sources in the pool should not be flooded (left=$remainingLava)")

        val entered = harness.run(maxTicks = 400) { enterNetherPortal() }
        assertTrue(entered, "agent should walk into the lit portal and reach the nether")
        assertEquals(Level.NETHER, harness.currentDimension)
        assertTrue(
            harness.totalTicks <= 550 && castTicks <= 450,
            "R3 streamlined inline cast+light+enter should hit <= 450t cast / <= 550t total " +
                "(was ${harness.totalTicks}t, cast=${castTicks}t)",
        )
        logger.info(
            "BENCHMARK R3 inline lava-pool cast+light: {} ticks, with enter nether: {} total ticks",
            castTicks,
            harness.totalTicks,
        )
    }

    @Test
    fun `a ravine cast creates underwater door air pocket and casts lit portal without water bucket`() {
        val world = TestWorld()
            .fill(-12, -2, -12, 12, -1, 12, McBlocks.STONE.defaultBlockState())
            .fill(-12, 0, -12, 12, 0, 12, McBlocks.STONE.defaultBlockState())
            .fill(-12, 1, -12, 12, 8, 12, McBlocks.WATER.defaultBlockState())
            // Underwater magma-ravine: lava pool at y = -1 beneath magma floor at y = 0, ocean water above
            .fill(1, -1, -2, 5, -1, 3, McBlocks.LAVA.defaultBlockState())
            .fill(1, 0, -2, 5, 0, 3, McBlocks.MAGMA_BLOCK.defaultBlockState())
            .set(2, 0, 0, McBlocks.OBSIDIAN.defaultBlockState())
            .set(3, 0, 0, McBlocks.OBSIDIAN.defaultBlockState())
            .set(1, 0, 0, McBlocks.STONE.defaultBlockState())
            .set(4, 0, 0, McBlocks.STONE.defaultBlockState())
            .set(2, 0, 1, McBlocks.STONE.defaultBlockState())
            .set(3, 0, 1, McBlocks.STONE.defaultBlockState())
            // Open ravine working ledge beside the underwater magma floor
            .fill(1, 1, 2, 4, 8, 3, McBlocks.AIR.defaultBlockState())
            .set(3, 1, 1, McBlocks.AIR.defaultBlockState())
            .set(3, 2, 1, McBlocks.AIR.defaultBlockState())
        val site = PortalSite(BlockPos(1, 0, 0), Direction.EAST, Direction.SOUTH, PortalKind.RAVINE)
        assertTrue(PortalFrames.findSites(world, BlockPos(2, 1, 1), radius = 12).any { it.kind == PortalKind.RAVINE })
        val harness = SpeedrunHarness(world, BlockPos(2, 1, 2))
        harness.give(Items.BUCKET, 1)
        harness.give(Items.OAK_DOOR, 2)
        harness.give(Items.COBBLESTONE, 32)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.STONE_PICKAXE, 1)

        val result = harness.run(maxTicks = 1800) { castNetherPortal(site, lavaRadius = 12) }
        val lit = assertIs<PortalResult.Lit>(result, "magma ravine portal cast failed: $result")
        assertTrue(lit.site.isFrameComplete(world), "all 10 underwater obsidian frame blocks should form")
        assertTrue(lit.site.isLit(world), "underwater magma ravine portal should be dried and lit")
        assertTrue(
            world.getBlockState(site.at(1, 1, 1)).`is`(BlockKind.DOOR),
            "should place door air pocket on ravine floor",
        )
        logger.info("BENCHMARK magma-ravine underwater portal cast+light: {} ticks", harness.totalTicks)
    }

    @Test
    fun `fallback overhead water-curtain cast works when pool has no inline corner shore`() {
        val world = lavaPoolWorld()
        val fallbackSite = PortalFrames.findSites(world, BlockPos(0, 1, 0), radius = 20)
            .first { it.kind == PortalKind.PILLAR }
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.WATER_BUCKET, 1)
        harness.give(Items.COBBLESTONE, 24)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.STONE_PICKAXE, 1)

        val result = harness.run(maxTicks = 2400) { castNetherPortal(fallbackSite, lavaRadius = 20) }
        val lit = assertIs<PortalResult.Lit>(result, "fallback overhead cast failed: $result")
        assertTrue(lit.site.isFrameComplete(world))
        assertTrue(lit.site.isLit(world))
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.WATER_BUCKET))
        logger.info("BENCHMARK fallback overhead water-curtain cast+light: {} ticks", harness.totalTicks)
    }

    @Test
    fun `repairs a ruined portal using carried obsidian and lava casting`() {
        val world = lavaPoolWorld()
        val site = PortalSite(BlockPos(0, 0, -2), Direction.EAST, Direction.SOUTH)
        // Pre-place 6 of the 10 obsidian blocks like a ruined portal
        for (pos in site.bottom + site.leftPillar + listOf(site.rightPillar.first())) {
            world.set(pos.x, pos.y, pos.z, McBlocks.OBSIDIAN.defaultBlockState())
        }
        val detected = assertNotNull(PortalFrames.findExisting(world, BlockPos(1, 1, 1)))
        assertEquals(4, detected.missingFrame(world).size)

        val harness = SpeedrunHarness(world, BlockPos(1, 1, 1))
        harness.give(Items.OBSIDIAN, 2)
        harness.give(Items.WATER_BUCKET, 1)
        harness.give(Items.COBBLESTONE, 24)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.STONE_PICKAXE, 1)

        val result = harness.run(maxTicks = 1800) { castNetherPortal(radius = 20) }
        val lit = assertIs<PortalResult.Lit>(result, "ruined portal repair failed: $result")
        assertTrue(lit.site.isFrameComplete(world))
        assertTrue(lit.site.isLit(world))
        logger.info("BENCHMARK ruined portal repair+light (4 missing): {} ticks", harness.totalTicks)
    }

    @Test
    fun `casts in solid rock beside the lava of a cave`() {
        val world = TestWorld()
            .fill(-14, -12, -14, 14, 6, 14, McBlocks.STONE.defaultBlockState())
            .fill(-1, 0, 4, 6, 3, 10, McBlocks.AIR.defaultBlockState())
            .fill(0, -1, 5, 5, -1, 9, McBlocks.LAVA.defaultBlockState())
            .fill(0, 0, 0, 0, 1, 4, McBlocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 0, 0))
        harness.give(Items.WATER_BUCKET, 1)
        harness.give(Items.COBBLESTONE, 24)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.STONE_PICKAXE, 1)
        val site = PortalFrames.findSites(world, BlockPos(0, 0, 0)).first { it.kind == PortalKind.ROCK }

        val result = harness.run(maxTicks = 4000) { castNetherPortal(site) }
        val lit = assertIs<PortalResult.Lit>(result, "rock cast failed: $result")
        assertTrue(lit.site.isLit(world))
        logger.info("BENCHMARK rock cast+light: {} ticks", harness.totalTicks)
    }

    @Test
    fun `site finder rejects small pools and crying obsidian frames`() {
        val tinyPool = TestWorld()
            .fill(-10, -1, -10, 10, 0, 10, McBlocks.STONE.defaultBlockState())
            .fill(2, 0, 2, 3, 0, 3, McBlocks.LAVA.defaultBlockState())
        assertTrue(PortalFrames.findSites(tinyPool, BlockPos(0, 1, 0), radius = 16).isEmpty())

        val cryingRuined = TestWorld().fill(-10, -1, -10, 10, 0, 10, McBlocks.STONE.defaultBlockState())
        val site = PortalSite(BlockPos(0, 0, 0), Direction.EAST, Direction.SOUTH)
        for (pos in site.frame) {
            cryingRuined.set(pos.x, pos.y, pos.z, McBlocks.OBSIDIAN.defaultBlockState())
        }
        val crying = site.topBar.first()
        cryingRuined.set(crying.x, crying.y, crying.z, McBlocks.CRYING_OBSIDIAN.defaultBlockState())
        assertNull(PortalFrames.findExisting(cryingRuined, BlockPos(1, 1, 2), radius = 16))
    }

    @Test
    fun `fillWater scoops water from a nearby source into an empty bucket`() {
        val world = TestWorld()
            .fill(-8, -1, -8, 8, 0, 8, McBlocks.STONE.defaultBlockState())
            .set(4, 0, 0, McBlocks.WATER.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.BUCKET, 1)

        val ok = harness.run(maxTicks = 300) { fillWater() }
        assertTrue(ok)
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.WATER_BUCKET))
        assertTrue(world.getBlockState(BlockPos(4, 0, 0)).`is`(Blocks.AIR))
        logger.info("BENCHMARK fillWater: {} ticks", harness.totalTicks)
    }
}
