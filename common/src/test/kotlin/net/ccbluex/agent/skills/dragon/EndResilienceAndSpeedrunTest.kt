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

package net.ccbluex.agent.skills.dragon

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.Speedrun
import net.ccbluex.agent.skills.games.speedrun.SpeedrunOptions
import net.ccbluex.agent.skills.games.speedrun.SplitTiming
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.nether.huntBlazes
import net.ccbluex.agent.skills.nether.netherBlindTravel
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castAndLightNetherPortal
import net.ccbluex.agent.skills.portal.enterNetherPortal
import net.ccbluex.agent.skills.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.speedrun.SpeedrunSplit
import net.ccbluex.agent.skills.speedrun.lootVillage
import net.ccbluex.agent.skills.stronghold.digDownTwoByOne
import net.ccbluex.agent.skills.stronghold.locateStronghold
import net.ccbluex.agent.skills.stronghold.prepareAndEnterEndPortal
import net.ccbluex.agent.world.Level
import net.minecraft.core.Direction
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndPortalFrameBlock
import net.minecraft.world.phys.Vec3 as McVec3
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Benchmarks and tests for End fight resilience (water-bucket MLG on upward dragon knockback, ender-pearl void fling
 * rescue, caged End crystal pillaring + blast-shield detonation) and the full [Speedrun] GameMode telemetry loop.
 *
 * @agent gemini-4-neon
 */
class EndResilienceAndSpeedrunTest {

    private val logger = LoggerFactory.getLogger("EndResilienceAndSpeedrunTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `waterBucketMlg catches high dragon knockback fall with zero fall damage and recovers bucket`() {
        val world = TestWorld().fill(-10, 0, -10, 10, 0, 10, Blocks.END_STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 16, 0), startDimension = Level.END)
        harness.give(Items.WATER_BUCKET, 1)
        harness.launchPlayerUpward(vy = -0.45)

        val saved = harness.run(maxTicks = 120) { recoverFromDragonKnockback() }
        assertTrue(saved, "water-bucket MLG should catch high fall")
        assertEquals(0f, harness.fallDamageTaken, "MLG water clutch must prevent all fall damage")
        assertTrue(harness.mlgSaves >= 1, "MLG save counter should record landing in water")
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.WATER_BUCKET), "water bucket should be recovered")
        logger.info("BENCHMARK End water-bucket MLG clutch (16-block drop): {} ticks", harness.totalTicks)
    }

    @Test
    fun `enderPearlRescue recovers back to End island when flung over the void`() {
        val world = TestWorld().fill(-8, 63, -8, 8, 63, 8, Blocks.END_STONE.defaultBlockState())
        // Player flung off the edge over the void at x = 14, y = 66
        val harness = SpeedrunHarness(world, BlockPos(14, 66, 0), startDimension = Level.END)
        harness.give(Items.ENDER_PEARL, 2)
        harness.launchPlayerUpward(vy = -0.5, vx = 0.2)

        val saved = harness.run(maxTicks = 120) { recoverFromDragonKnockback(BlockPos(0, 63, 0)) }
        assertTrue(saved, "ender pearl should teleport player safely back to End island")
        assertTrue(harness.enderPearlsLanded >= 1)
        assertTrue(harness.mcPlayer.x in -9.0..9.0 && harness.mcPlayer.z in -9.0..9.0)
        logger.info("BENCHMARK End void-fling ender-pearl rescue: {} ticks", harness.totalTicks)
    }

    @Test
    fun `destroyCagedCrystal pillars up, breaks iron bar, places blast shield, detonates crystal, and MLGs down`() {
        val world = TestWorld().fill(-12, 0, -12, 12, 0, 12, Blocks.END_STONE.defaultBlockState())
            // Obsidian pillar with iron-bar cage at y = 7
            .fill(5, 1, -1, 7, 6, 1, Blocks.OBSIDIAN.defaultBlockState())
            .fill(5, 7, -1, 7, 8, 1, Blocks.IRON_BARS.defaultBlockState())
            .set(6, 7, 0, Blocks.AIR.defaultBlockState())
            .set(6, 8, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.END)
        harness.give(Items.COBBLESTONE, 24)
        harness.give(Items.IRON_PICKAXE, 1)
        harness.give(Items.WATER_BUCKET, 1)
        val crystal = EndCrystal(EntityTypes.END_CRYSTAL, harness.mcLevel).apply { setPos(6.5, 7.0, 0.5) }
        harness.mcLevel.add(crystal)

        val destroyed = harness.run(maxTicks = 800) { destroyEndCrystals(radius = 32.0) }
        assertEquals(1, destroyed, "caged pillar crystal should be destroyed")
        assertFalse(crystal.isAlive)
        assertTrue(harness.crystalShieldBlocks >= 1, "should place a blast-shield block in front of feet")
        assertEquals(0f, harness.fallDamageTaken, "should MLG down from pillar with zero fall damage")
        logger.info("BENCHMARK caged End crystal pillar + bar break + shield + MLG: {} ticks", harness.totalTicks)
    }

    @Test
    fun `Speedrun GameMode drives End fight to completion and records split timings`() {
        val world = TestWorld().fill(-24, 0, -24, 24, 0, 24, Blocks.END_STONE.defaultBlockState())
        val fountain = BlockPos(0, 1, 0)
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (abs(dx) == 2 && abs(dz) == 2) continue
                world.set(dx, 0, dz, Blocks.BEDROCK.defaultBlockState())
            }
        }
        for (dy in 0..3) world.set(0, 1 + dy, 0, Blocks.BEDROCK.defaultBlockState())
        for (dir in listOf(BlockPos(0, 1, 3), BlockPos(0, 1, -3), BlockPos(3, 1, 0), BlockPos(-3, 1, 0))) {
            world.set(dir.x, dir.y, dir.z, Blocks.BEDROCK.defaultBlockState())
        }

        val harness = SpeedrunHarness(world, BlockPos(0, 1, 8), startDimension = Level.END)
        val dragon = EnderDragon(EntityTypes.ENDER_DRAGON, harness.mcLevel).apply { setPos(0.5, 16.0, 0.5) }
        harness.registerDragon(dragon, fountain)
        harness.give(Items.OBSIDIAN, 3)
        repeat(6) { harness.give(Blocks.BED.white().asItem(), 1) }

        val reported = ArrayList<SplitTiming>()
        val mode = Speedrun(SpeedrunOptions()) { reported += it }
        val elapsed = harness.runGameMode(mode, maxTicks = 1200) { mode.isComplete }

        assertTrue(mode.isComplete, "Speedrun GameMode should finish the Ender Dragon split and return portal")
        assertEquals(SpeedrunSplit.COMPLETE, mode.currentSplit)
        assertTrue(reported.any { it.split == SpeedrunSplit.ENDER_DRAGON && it.durationTicks > 0 })
        assertEquals(Level.OVERWORLD, harness.currentDimension)
        logger.info(
            "BENCHMARK Speedrun GameMode EnderDragon split: {} ticks (timings={})",
            elapsed,
            mode.splitTimings,
        )
    }

    @Test
    fun `full staged spawn-to-dragon speedrun pipeline completes every split`() {
        val (villageTicks, portalTicks) = runStagedOverworldSplits()
        val netherTicks = runStagedNetherSplit()
        val strongholdTicks = runStagedStrongholdSplit()
        val dragonTicks = runStagedDragonSplit()
        val total = villageTicks + portalTicks + netherTicks + strongholdTicks + dragonTicks
        logger.info(
            "BENCHMARK FULL STAGED PIPELINE total={}t " +
                "(village={}t, portal={}t, nether={}t, stronghold={}t, dragon={}t)",
            total,
            villageTicks,
            portalTicks,
            netherTicks,
            strongholdTicks,
            dragonTicks,
        )
    }

    private fun runStagedOverworldSplits(): Pair<Int, Int> {
        val overworld = TestWorld().fill(-16, -2, -16, 16, 0, 16, Blocks.STONE.defaultBlockState())
            .set(3, 1, 0, Blocks.HAY_BLOCK.defaultBlockState())
            .fill(4, 0, 3, 7, 0, 6, Blocks.LAVA.defaultBlockState())
        val owHarness = SpeedrunHarness(overworld, BlockPos(0, 1, 0))
        owHarness.give(Items.STONE_AXE, 1)
        owHarness.give(Items.STONE_PICKAXE, 1)
        owHarness.give(Items.COBBLESTONE, 32)
        owHarness.give(Items.WATER_BUCKET, 1)
        owHarness.give(Items.FLINT_AND_STEEL, 1)
        val golem = IronGolem(EntityTypes.IRON_GOLEM, owHarness.mcLevel).apply { setPos(2.5, 1.0, -3.5) }
        owHarness.registerIronGolem(golem, ironDrops = 4)
        val village = owHarness.run(maxTicks = 800) { lootVillage(radius = 20, targetBeds = 0, targetHay = 1) }
        val villageTicks = owHarness.totalTicks
        assertEquals(1, village.hayHarvested)

        val portalRes = owHarness.run(maxTicks = 800) { castAndLightNetherPortal(radius = 20) }
        assertIs<PortalResult.Lit>(portalRes)
        assertTrue(owHarness.run(maxTicks = 300) { enterNetherPortal() })
        return villageTicks to (owHarness.totalTicks - villageTicks)
    }

    private fun runStagedNetherSplit(): Int {
        val nether = TestWorld().fill(-16, -2, -16, 28, 0, 16, Blocks.NETHER_BRICKS.defaultBlockState())
            .set(-4, 0, 0, Blocks.AIR.defaultBlockState())
            .set(-4, -1, 0, Blocks.AIR.defaultBlockState())
        val nHarness = SpeedrunHarness(nether, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        nHarness.give(Items.IRON_SWORD, 1)
        nHarness.give(Items.GOLD_INGOT, 12)
        nHarness.give(Items.OBSIDIAN, 12)
        nHarness.give(Items.FLINT_AND_STEEL, 1)
        nHarness.give(Items.COBBLESTONE, 16)
        repeat(3) { i ->
            val blaze = Blaze(EntityTypes.BLAZE, nHarness.mcLevel).apply { setPos(5.5 + i * 1.5, 1.0, 0.5) }
            nHarness.registerBlaze(blaze, rodsOnDeath = 3)
        }
        repeat(4) { i ->
            val piglin = Piglin(EntityTypes.PIGLIN, nHarness.mcLevel).apply {
                setPos(-3.7 + (i % 2) * 0.4, -1.0, 0.3 + (i / 2) * 0.4)
            }
            nHarness.registerPiglin(piglin, dropItem = Items.ENDER_PEARL, dropCount = 4)
        }
        assertTrue(nHarness.run(maxTicks = 800) { huntBlazes(targetRods = 7) })
        assertTrue(nHarness.run(maxTicks = 400) { barterWithPiglins(BarterGoals(enderPearls = 12)) })
        val exitRes = nHarness.run(maxTicks = 800) { netherBlindTravel(16, 0, buildExitPortal = true) }
        assertIs<PortalResult.Lit>(exitRes)
        return nHarness.totalTicks
    }

    private fun runStagedStrongholdSplit(): Int {
        val shWorld = TestWorld().fill(-60, 0, -60, 60, 6, 60, Blocks.STONE.defaultBlockState())
            .fill(-3, 1, -3, 10, 4, 5, Blocks.STONE_BRICKS.defaultBlockState())
            .fill(-2, 2, -2, 9, 3, 4, Blocks.AIR.defaultBlockState())
        val shHarness = SpeedrunHarness(shWorld, BlockPos(0, 7, 0))
        // Authentic Ring 1 starter staircase chunk (94, -47) -> (1508, 40, -748) for 1-eye sub-pixel lock
        shHarness.strongholdTarget = McVec3(1508.0, 40.0, -748.0)
        shHarness.give(Items.ENDER_EYE, 16)
        shHarness.give(Items.IRON_PICKAXE, 1)
        assertNotNull(shHarness.run(maxTicks = 900) { locateStronghold(offsetDistance = 36.0, maxThrows = 3) })
        shHarness.mcPlayer.setPos(0.5, 7.0, 0.5)
        assertNotNull(shHarness.run(maxTicks = 800) { digDownTwoByOne(targetY = 2, stopOnStronghold = true) })
        placeEndRing(shWorld, BlockPos(6, 1, 1))
        assertTrue(shHarness.run(maxTicks = 900) { prepareAndEnterEndPortal(radius = 16) })
        return shHarness.totalTicks
    }

    private fun runStagedDragonSplit(): Int {
        val endWorld = TestWorld().fill(-20, 0, -20, 20, 0, 20, Blocks.END_STONE.defaultBlockState())
        val fountain = BlockPos(0, 1, 0)
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (abs(dx) == 2 && abs(dz) == 2) continue
                endWorld.set(dx, 0, dz, Blocks.BEDROCK.defaultBlockState())
            }
        }
        for (dy in 0..3) endWorld.set(0, 1 + dy, 0, Blocks.BEDROCK.defaultBlockState())
        val endHarness = SpeedrunHarness(endWorld, BlockPos(0, 1, 8), startDimension = Level.END)
        val dragon = EnderDragon(EntityTypes.ENDER_DRAGON, endHarness.mcLevel).apply { setPos(0.5, 16.0, 0.5) }
        endHarness.registerDragon(dragon, fountain)
        endHarness.give(Items.OBSIDIAN, 3)
        repeat(6) { endHarness.give(Blocks.BED.white().asItem(), 1) }
        val mode = Speedrun()
        val dragonTicks = endHarness.runGameMode(mode, maxTicks = 1200) { mode.isComplete }
        assertTrue(mode.isComplete)
        return dragonTicks
    }

    private fun placeEndRing(world: TestWorld, center: BlockPos) {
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
