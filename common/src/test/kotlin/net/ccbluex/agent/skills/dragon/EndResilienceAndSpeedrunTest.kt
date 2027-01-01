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
import net.ccbluex.agent.skills.games.speedrun.SpeedrunListener
import net.ccbluex.agent.skills.games.speedrun.SplitTiming
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.games.speedrun.SpeedrunSplit
import net.ccbluex.agent.world.Level
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val mode = Speedrun(SpeedrunOptions(), object : SpeedrunListener {
            override fun splitEnded(timing: SplitTiming) {
                reported += timing
            }
        })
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
}
