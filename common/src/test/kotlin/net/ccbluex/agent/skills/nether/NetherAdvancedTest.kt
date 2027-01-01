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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinBrute
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Benchmarks and tests for Nether structure detection & quadrant search, Fire Resistance drinking, ghast fireball
 * deflection, and Nether `/8` blind travel with exit portal construction.
 *
 * @agent gemini-4-neon
 */
class NetherAdvancedTest {

    private val logger = LoggerFactory.getLogger("NetherAdvancedTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `detects Fortress and Bastion block signatures and calculates optimal Nether blind-travel ring`() {
        val world = TestWorld().fill(-32, 0, -32, 32, 0, 32, Blocks.NETHERRACK.defaultBlockState())
        world.fill(14, 1, 10, 16, 2, 10, Blocks.NETHER_BRICKS.defaultBlockState())
        world.set(15, 3, 10, Blocks.NETHER_BRICK_FENCE.defaultBlockState())
        world.fill(-14, 1, -12, -12, 1, -12, Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState())
        world.set(-13, 2, -12, Blocks.GILDED_BLACKSTONE.defaultBlockState())

        val fortress = assertNotNull(NetherStructures.detectFortress(world, BlockPos(0, 1, 0), radius = 32))
        val bastion = assertNotNull(NetherStructures.detectBastion(world, BlockPos(0, 1, 0), radius = 32))
        assertTrue(fortress.x in 14..16)
        assertNotNull(NetherStructures.detectFortress(world, BlockPos(0, 45, 0), radius = 32))
        assertTrue(bastion.x in -14..-12)

        val (bx, bz) = NetherStructures.optimalBlindTravelCoords(120, -90, ringRadius = 200)
        val radius = hypot(bx.toDouble(), bz.toDouble())
        assertTrue(radius in 195.0..205.0, "optimal blind-travel coords should sit on ~200 Nether ring (got $radius)")

        val est = StrongholdEstimate(1600.0, -800.0, 100, -50, 4.0, 15.0, 2)
        assertEquals(200 to -100, NetherStructures.blindTravelTarget(est, 0, 0))
    }

    @Test
    fun `deflects approaching ghast fireball and drinks Fire Resistance near lava`() {
        val world = TestWorld().fill(-16, 0, -16, 16, 0, 16, Blocks.NETHERRACK.defaultBlockState())
            .set(2, 0, 0, Blocks.LAVA.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        harness.giveFireResistancePotion()

        val drank = harness.run(maxTicks = 120) { drinkFireResistance() }
        assertTrue(drank, "should drink carried Fire Resistance potion")
        assertTrue(harness.body.player.hasEffect(MobEffects.FIRE_RESISTANCE))

        val fb = LargeFireball(EntityTypes.FIREBALL, harness.mcLevel).apply { setPos(4.5, 2.2, 0.5) }
        harness.registerFireball(fb, Vec3(-0.35, 0.0, 0.0))

        val deflected = harness.run(maxTicks = 40) {
            var acted = false
            tickConditional(30) {
                if (tickNetherDefense()) acted = true
                harness.fireballsDeflected > 0
            }
            acted
        }
        assertTrue(deflected && harness.fireballsDeflected >= 1, "should punch and deflect incoming ghast fireball")
        assertEquals(0, harness.fireballHitsTaken, "deflected fireball must not hit player")
        logger.info("BENCHMARK fire-res drink + ghast fireball deflect: {} ticks", harness.totalTicks)
    }

    @Test
    fun `netherBlindTravel navigates to stronghold Nether coords and builds + lights obsidian exit portal`() {
        val world = TestWorld().fill(-8, 0, -8, 28, 0, 12, Blocks.NETHERRACK.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        harness.give(Items.OBSIDIAN, 12)
        harness.give(Items.FLINT_AND_STEEL, 1)
        harness.give(Items.COBBLESTONE, 16)

        val result = harness.run(maxTicks = 900) {
            netherBlindTravel(targetNetherX = 16, targetNetherZ = 0, buildExitPortal = true)
        }
        val lit = assertIs<PortalResult.Lit>(result, "blind travel exit portal failed: $result")
        assertTrue(lit.site.isFrameComplete(world), "exit portal frame should be complete obsidian")
        assertTrue(lit.site.isLit(world), "exit portal should be lit")
        assertTrue(hypot(harness.mcPlayer.x - 16.5, harness.mcPlayer.z - 0.5) <= 10.0)
        logger.info("BENCHMARK Nether /8 blind travel + obsidian exit portal: {} ticks", harness.totalTicks)
    }

    @Test
    fun `BastionRouting boxes up to block piglin and brute sightlines before mining gold and looting chest`() {
        val world = TestWorld().fill(-16, 0, -16, 16, 0, 16, Blocks.BLACKSTONE.defaultBlockState())
            .set(3, 1, 0, Blocks.GOLD_BLOCK.defaultBlockState())
            .set(3, 2, 0, Blocks.GOLD_BLOCK.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        harness.registerChest(
            BlockPos(3, 1, 2),
            listOf(ItemStack(Items.GOLD_INGOT, 8), ItemStack(Items.OBSIDIAN, 6)),
        )
        val guardPiglin = Piglin(EntityTypes.PIGLIN, harness.mcLevel).apply { setPos(-5.5, 1.0, 0.5) }
        val guardBrute = PiglinBrute(EntityTypes.PIGLIN_BRUTE, harness.mcLevel).apply { setPos(2.5, 1.0, -5.5) }
        harness.registerPiglin(guardPiglin)
        harness.registerPiglinBrute(guardBrute)
        harness.give(Items.IRON_PICKAXE, 1)
        harness.give(Items.COBBLESTONE, 32)

        val result = harness.run(maxTicks = 800) { raidBastionForGold(targetGoldIngots = 24, radius = 16) }
        assertTrue(result.boxedUp, "should box up against watching piglin and brute before looting/mining")
        assertTrue(result.goldBlocksMined >= 2, "should mine bastion gold blocks (mined=${result.goldBlocksMined})")
        assertTrue(result.chestsLooted >= 1, "should safely loot bastion chest")
        assertEquals(0, harness.bastionAggroTriggers, "enclosure walls must block all piglin/brute line of sight")
        assertTrue(
            harness.mcPlayer.inventory.countItem(Items.GOLD_INGOT) >= 24,
            "mined gold blocks + chest ingots should yield >= 24 ingots",
        )
        logger.info(
            "BENCHMARK Bastion safe box-up + gold mining + chest raid (0 aggro): {} ticks",
            harness.totalTicks,
        )
    }

    @Test
    fun `the search skips a region with a fortress and never looks twice`() {
        assertEquals(NetherRegion(0, 0), NetherRegions.regionOf(0, 0))
        assertEquals(NetherRegion(0, 0), NetherRegions.regionOf(431, 431))
        assertEquals(NetherRegion(1, 0), NetherRegions.regionOf(432, 0))
        assertEquals(NetherRegion(-1, -1), NetherRegions.regionOf(-16, -16))

        val world = TestWorld().fill(-32, 0, -32, 32, 0, 32, Blocks.NETHERRACK.defaultBlockState())
            .fill(10, 1, 8, 12, 2, 8, Blocks.NETHER_BRICKS.defaultBlockState())
        val excluded = assertNotNull(
            NetherRegions.detectExcludedRegion(world, BlockPos(0, 1, 0), NetherStructure.BASTION, radius = 32),
        )
        assertEquals(NetherRegion(0, 0), excluded)

        val searched = arrayListOf(BlockPos(360, 64, 180))
        repeat(8) {
            searched += assertNotNull(NetherRegions.nextSearchPoint(searched.last(), searched, setOf(excluded), 112))
        }
        assertEquals(searched.size, searched.distinct().size)
        assertTrue(searched.drop(1).none { NetherRegions.regionOf(it) == excluded })
    }

    @Test
    fun `BastionRegions classifies TREASURE, BRIDGE, STABLES, and HOUSING archetypes accurately`() {
        val treasureWorld = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.BLACKSTONE.defaultBlockState())
            .fill(2, 1, 2, 4, 1, 4, Blocks.MAGMA_BLOCK.defaultBlockState())
            .fill(2, 0, 2, 4, 0, 4, Blocks.LAVA.defaultBlockState())
            .fill(5, 1, 2, 6, 2, 3, Blocks.GOLD_BLOCK.defaultBlockState())
        val treasure = BastionRegions.classifyArchetype(treasureWorld, BlockPos(3, 1, 3), radius = 10, depth = 4)
        assertEquals(BastionArchetype.TREASURE, treasure.archetype)
        assertTrue(treasure.prioritizeGoldBlocks)

        val bridgeWorld = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.BLACKSTONE.defaultBlockState())
            .fill(1, 1, 1, 3, 1, 2, Blocks.GLOWSTONE.defaultBlockState())
            .fill(1, 2, 1, 2, 2, 2, Blocks.CRYING_OBSIDIAN.defaultBlockState())
            .fill(4, 1, 1, 5, 2, 1, Blocks.GOLD_BLOCK.defaultBlockState())
        val bridge = BastionRegions.classifyArchetype(bridgeWorld, BlockPos(2, 1, 2), radius = 10, depth = 4)
        assertEquals(BastionArchetype.BRIDGE, bridge.archetype)
        assertTrue(bridge.prioritizeGoldBlocks)

        val stablesWorld = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.BLACKSTONE.defaultBlockState())
            .fill(1, 1, 1, 4, 2, 2, Blocks.GILDED_BLACKSTONE.defaultBlockState())
        val stables = BastionRegions.classifyArchetype(stablesWorld, BlockPos(2, 1, 2), radius = 10, depth = 4)
        assertEquals(BastionArchetype.STABLES, stables.archetype)

        val housingWorld = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.BLACKSTONE.defaultBlockState())
            .fill(1, 1, 1, 4, 1, 3, Blocks.SOUL_SAND.defaultBlockState())
            .fill(1, 2, 1, 4, 2, 2, Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState())
        val housing = BastionRegions.classifyArchetype(housingWorld, BlockPos(2, 1, 2), radius = 10, depth = 4)
        assertEquals(BastionArchetype.HOUSING, housing.archetype)
    }

    @Test
    fun `walks on past a fireball that hangs in the air`() {
        val world = TestWorld().fill(-3, 0, -3, 30, 0, 3, Blocks.NETHERRACK.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), Level.NETHER)
        val fireball = LargeFireball(EntityTypes.FIREBALL, harness.mcLevel).apply { setPos(40.0, 2.6, 0.5) }
        harness.mcLevel.add(fireball.also { it.setDeltaMovement(-0.5, 0.0, 0.0) })
        assertTrue(harness.run { walkThroughNether(Vec3(25.5, 1.0, 0.5), 1.0) })
    }
}
