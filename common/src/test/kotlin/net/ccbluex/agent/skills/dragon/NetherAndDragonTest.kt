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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.barterInPit
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.nether.corralPiglinsInPit
import net.ccbluex.agent.skills.nether.huntBlazes
import net.ccbluex.agent.skills.speedrun.SpeedrunGoal
import net.ccbluex.agent.skills.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.speedrun.SpeedrunPlanner
import net.ccbluex.agent.skills.speedrun.SpeedrunSplit
import net.ccbluex.agent.skills.speedrun.SpeedrunState
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EnderDragon as AgentEnderDragon
import net.ccbluex.agent.world.item.Items as AgentItems
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end simulations of Nether bartering, Blaze hunting, End Crystal destruction, one-cycle Ender Dragon bed
 * bombing, and the full Any% speedrun progression planner.
 *
 * @agent gemini-4-neon
 */
class NetherAndDragonTest {

    private val logger = LoggerFactory.getLogger("NetherAndDragonTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `barterWithPiglins trades gold ingots and collects twelve ender pearls`() {
        val world = TestWorld().fill(-12, 0, -12, 12, 0, 12, Blocks.NETHERRACK.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        val piglin = Piglin(EntityTypes.PIGLIN, harness.mcLevel)
        piglin.setPos(5.5, 1.0, 0.5)
        harness.registerPiglin(piglin, dropItem = Items.ENDER_PEARL, dropCount = 4)
        harness.give(Items.GOLD_INGOT, 8)

        val met = harness.run(maxTicks = 800) { barterWithPiglins(BarterGoals(enderPearls = 12)) }
        assertTrue(met, "should barter 3 gold ingots for 12 ender pearls")
        assertTrue(harness.mcPlayer.inventory.countItem(Items.ENDER_PEARL) >= 12)
        assertEquals(5, harness.mcPlayer.inventory.countItem(Items.GOLD_INGOT), "should spend only 3 gold")
        logger.info("BENCHMARK barterWithPiglins (12 pearls / 3 trades): {} ticks", harness.totalTicks)
    }

    @Test
    fun `parallel multi-piglin pit bartering collects twelve pearls in one admire wave`() {
        val world = TestWorld().fill(-12, -2, -12, 12, 0, 12, Blocks.NETHERRACK.defaultBlockState())
            .set(2, 0, 0, Blocks.AIR.defaultBlockState())
            .set(2, -1, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(1, 1, 0), startDimension = Level.NETHER)
        repeat(4) { i ->
            val piglin = Piglin(EntityTypes.PIGLIN, harness.mcLevel)
            piglin.setPos(2.3 + (i % 2) * 0.4, -1.0, 0.3 + (i / 2) * 0.4)
            harness.registerPiglin(piglin, dropItem = Items.ENDER_PEARL, dropCount = 4)
        }
        harness.give(Items.GOLD_INGOT, 16)

        val met = harness.run(maxTicks = 400) { barterWithPiglins(BarterGoals(enderPearls = 12)) }
        assertTrue(met, "4 piglins in pit should deliver 12+ ender pearls in 1 parallel wave")
        assertTrue(harness.mcPlayer.inventory.countItem(Items.ENDER_PEARL) >= 12)
        assertTrue(
            harness.totalTicks <= 125,
            "parallel pit bartering should finish in <= 125t (got ${harness.totalTicks}t)",
        )
        logger.info("BENCHMARK parallel 4-piglin pit bartering (12 pearls): {} ticks", harness.totalTicks)
    }

    @Test
    fun `corralPiglinsInPit digs 2-deep pit, lures piglins with gold, and barters in parallel`() {
        val world = TestWorld().fill(-12, -2, -12, 12, 0, 12, Blocks.NETHERRACK.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        harness.give(Items.IRON_PICKAXE, 1)
        harness.give(Items.GOLD_INGOT, 16)
        repeat(4) { i ->
            val piglin = Piglin(EntityTypes.PIGLIN, harness.mcLevel)
            piglin.setPos(4.5 + i * 0.6, 1.0, (i - 1.5) * 0.8)
            harness.registerPiglin(piglin, dropItem = Items.ENDER_PEARL, dropCount = 4)
        }

        val pit = assertNotNull(harness.run(maxTicks = 400) { corralPiglinsInPit(targetPiglins = 4) })
        assertTrue(pit.piglinCount >= 3, "should lure piglins into dug 2-deep pit (got ${pit.piglinCount})")
        val met = harness.run(maxTicks = 400) { barterInPit(pit, BarterGoals(enderPearls = 12)) }
        assertTrue(met, "should finish bartering 12 pearls from newly corralled pit")
        assertTrue(harness.mcPlayer.inventory.countItem(Items.ENDER_PEARL) >= 12)
        logger.info("BENCHMARK corral 4 piglins + parallel pit barter (12 pearls): {} ticks", harness.totalTicks)
    }

    @Test
    fun `huntBlazes raises shield on fireball charge, throws snowballs, and collects blaze rods`() {
        val world = TestWorld().fill(-16, 0, -16, 16, 0, 16, Blocks.NETHER_BRICKS.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.NETHER)
        harness.give(Items.IRON_SWORD, 1)
        harness.give(Items.SNOWBALL, 16)
        harness.setOffhand(Items.SHIELD, 1)

        for (i in 0 until 3) {
            val blaze = Blaze(EntityTypes.BLAZE, harness.mcLevel)
            blaze.setPos(6.5 + i * 2.0, 1.0, 0.5)
            harness.registerBlaze(blaze, rodsOnDeath = 1)
        }

        val ok = harness.run(maxTicks = 800) { huntBlazes(targetRods = 3) }
        assertTrue(ok, "should kill 3 blazes and collect 3 blaze rods")
        assertEquals(3, harness.mcPlayer.inventory.countItem(Items.BLAZE_ROD))
        assertTrue(harness.shieldRaisedTicks > 0, "should raise shield when blaze charges fireballs")
        logger.info(
            "BENCHMARK huntBlazes (3 blazes, shieldTicks={}): {} ticks",
            harness.shieldRaisedTicks,
            harness.totalTicks,
        )
    }

    @Test
    fun `destroyEndCrystals shoots tall uncaged crystals with ballistic bow aim`() {
        val world = TestWorld().fill(-30, 0, -30, 30, 0, 30, Blocks.END_STONE.defaultBlockState())
            .fill(18, 1, 0, 20, 14, 2, Blocks.OBSIDIAN.defaultBlockState())
            .fill(-16, 1, 10, -14, 10, 12, Blocks.OBSIDIAN.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), startDimension = Level.END)
        harness.give(Items.BOW, 1)
        harness.give(Items.ARROW, 16)

        val c1 = EndCrystal(EntityTypes.END_CRYSTAL, harness.mcLevel).apply { setPos(19.5, 15.0, 1.5) }
        val c2 = EndCrystal(EntityTypes.END_CRYSTAL, harness.mcLevel).apply { setPos(-15.5, 11.0, 11.5) }
        harness.mcLevel.add(c1)
        harness.mcLevel.add(c2)

        assertNotNull(
            EndCrystals.ballisticRotation(world, Vec3(0.5, 2.62, 0.5), Vec3(19.5, 16.0, 1.5), 3.0, 0.05),
            "ballistic solver should find unobstructed arc to tall pillar crystal",
        )

        val destroyed = harness.run(maxTicks = 600) { destroyEndCrystals(radius = 64.0) }
        assertEquals(2, destroyed, "both pillar crystals should be shot down")
        assertFalse(c1.isAlive)
        assertFalse(c2.isAlive)
        logger.info("BENCHMARK destroyEndCrystals (2 tall pillars by bow): {} ticks", harness.totalTicks)
    }

    @Test
    fun `ballisticRotation clears obsidian pillar lip from vanilla arrow spawn height`() {
        val world = TestWorld().fill(184, 79, 184, 216, 79, 216, Blocks.END_STONE.defaultBlockState())
            .fill(210, 80, 199, 212, 88, 201, Blocks.OBSIDIAN.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(200, 80, 208), startDimension = Level.END)
        harness.give(Items.BOW, 1)
        harness.give(Items.ARROW, 16)
        val crystal = EndCrystal(EntityTypes.END_CRYSTAL, harness.mcLevel).apply { setPos(211.5, 89.0, 200.5) }
        harness.mcLevel.add(crystal)

        val launch = Vec3(200.5, 81.52, 208.5)
        val rotation = EndCrystals.ballisticRotation(world, launch, Vec3(211.5, 90.0, 200.5), 3.0, 0.05)
        assertNotNull(rotation, "should find unobstructed direct arc above obsidian pillar lip")
        assertTrue(
            rotation.xRot < -34.5f,
            "chosen pitch ${rotation.xRot} must clear obsidian pillar corner instead of grazing it",
        )

        val destroyed = harness.run(maxTicks = 400) { destroyEndCrystals(radius = 32.0) }
        assertEquals(1, destroyed, "crystal atop 3x3 obsidian pillar should be shot cleanly on first volley")
        assertFalse(crystal.isAlive)
    }

    @Test
    fun `fightEnderDragon executes one-cycle bed kill with blast shield and enters return portal`() {
        val world = TestWorld().fill(-24, 0, -24, 24, 0, 24, Blocks.END_STONE.defaultBlockState())
        val fountain = BlockPos(0, 1, 0)
        // Build authentic central End exit bedrock fountain rim & 4-high pillar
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
        val dragon = EnderDragon(EntityTypes.ENDER_DRAGON, harness.mcLevel)
        dragon.setPos(0.5, 16.0, 0.5)
        harness.registerDragon(dragon, fountain)
        // Also spawn a crystal to verify one-cycle skips crystal detour when carrying >= 5 beds
        val crystal = EndCrystal(EntityTypes.END_CRYSTAL, harness.mcLevel).apply { setPos(20.5, 16.0, 0.5) }
        harness.mcLevel.add(crystal)

        harness.give(Items.OBSIDIAN, 3)
        repeat(6) { harness.give(Blocks.BED.white().asItem(), 1) }

        val result = harness.run(maxTicks = 1200) { fightEnderDragon() }
        val defeated = assertIs<DragonResult.Defeated>(result)
        assertTrue(defeated.bedsUsed in 5..6, "200 HP dragon should die in 5 beds (got ${defeated.bedsUsed})")
        assertEquals(0, defeated.crystalsDestroyed, "one-cycle with >= 5 beds should skip crystals")
        assertTrue(defeated.enteredReturnPortal, "should step into the exit portal after defeating dragon")
        assertEquals(0, harness.bedsDetonatedDuringIFrames, "no bed should be wasted during hurtTime i-frames")
        assertTrue(harness.blastShieldProtectedBlasts >= 1, "blast shield block should sit between bed and player")
        assertEquals(Level.OVERWORLD, harness.currentDimension, "return portal should exit The End")
        assertTrue(
            harness.totalTicks <= 90,
            "R3 10t-cadence one-cycle should beat <= 90t vs R2 146t (got ${harness.totalTicks}t)",
        )
        logger.info(
            "BENCHMARK fightEnderDragon one-cycle ({} beds, 0 i-frame wastes): {} ticks",
            defeated.bedsUsed,
            harness.totalTicks,
        )
    }

    @Test
    fun `executeZeroCycle kills orbiting Ender Dragon atop obsidian pillar with zero i-frame wastes`() {
        val world = TestWorld().fill(-24, 0, -24, 24, 0, 24, Blocks.END_STONE.defaultBlockState())
            .fill(-1, 1, -1, 1, 10, 1, Blocks.OBSIDIAN.defaultBlockState())
            .fill(0, 1, 2, 0, 9, 2, Blocks.OBSIDIAN.defaultBlockState())
        val pillarTop = BlockPos(0, 10, 0)
        val site = assertNotNull(ZeroCycle.findPillarTopSite(world, BlockPos(0, 10, 2), radius = 8))
        val harness = SpeedrunHarness(world, site.standPos, startDimension = Level.END)
        val dragon = EnderDragon(EntityTypes.ENDER_DRAGON, harness.mcLevel)
        dragon.setPos(0.5, 13.0, 0.5)
        harness.registerZeroCycleDragon(dragon, pillarTop)
        harness.give(Items.OBSIDIAN, 2)
        repeat(6) { harness.give(Blocks.BED.white().asItem(), 1) }

        val result = harness.run(maxTicks = 600) { executeZeroCycle(site, timeoutTicks = 400) }
        val defeated = assertIs<DragonResult.Defeated>(result)
        assertTrue(
            defeated.bedsUsed in 5..6,
            "zero-cycle should kill 200 HP dragon in 5 beds (got ${defeated.bedsUsed})",
        )
        assertEquals(0, harness.bedsDetonatedDuringIFrames, "zero-cycle must respect hurtTime == 0")
        assertTrue(harness.blastShieldProtectedBlasts >= 1, "pillar shield block should protect player")
        logger.info(
            "BENCHMARK zero-cycle pillar-top kill ({} beds, 0 i-frame wastes): {} ticks",
            defeated.bedsUsed,
            harness.totalTicks,
        )
    }

    @Test
    fun `DragonOrbit ranks uncaged pillars, predicts 24-node orbit, and autonomousZeroCycle dodges breath cloud`() {
        assertEquals(24, DragonOrbit.nodes().size)
        assertTrue(DragonOrbit.neighborsOf(0).isNotEmpty())
        val world = TestWorld().fill(-24, 0, -24, 24, 0, 24, Blocks.END_STONE.defaultBlockState())
            // Closer caged pillar at (-6, 1..10, 0) — must be penalized behind uncaged pillar
            .fill(-7, 1, -1, -5, 10, 1, Blocks.OBSIDIAN.defaultBlockState())
            .fill(-7, 11, -1, -5, 12, 1, Blocks.IRON_BARS.defaultBlockState())
            // Uncaged front pillar at (4, 1..10, 0) with standing ledge (4, 10, 2) + dodge ledge (5, 10, 2)
            .fill(3, 1, -1, 5, 10, 1, Blocks.OBSIDIAN.defaultBlockState())
            .fill(4, 1, 2, 5, 9, 2, Blocks.OBSIDIAN.defaultBlockState())
            .fill(4, 1, 3, 5, 9, 3, Blocks.OBSIDIAN.defaultBlockState())
        val uncagedTop = BlockPos(4, 10, 0)
        val harness = SpeedrunHarness(world, BlockPos(4, 10, 2), startDimension = Level.END)
        val dragon = EnderDragon(EntityTypes.ENDER_DRAGON, harness.mcLevel).apply {
            setPos(4.5, 13.0, 0.5)
            setDeltaMovement(0.0, 0.0, 0.72)
        }
        harness.registerZeroCycleDragon(dragon, uncagedTop)
        val agentDragon = harness.body.level.getEntitiesOfClass(
            AgentEnderDragon::class.java,
            harness.body.player.boundingBox.inflate(64.0),
        ).first()
        val ranked = DragonOrbit.rankZeroCyclePillars(world, agentDragon, BlockPos(4, 10, 2), radius = 32)
        assertTrue(ranked.size >= 2, "should detect both obsidian pillars (got ${ranked.size})")
        assertFalse(ranked.first().hasCage, "uncaged pillar must outrank caged pillar")
        assertEquals(uncagedTop, ranked.first().site.pillarTop)

        // Place a dragon-breath AreaEffectCloud right on standPos so zero-cycle must sidestep without aborting
        val breath = AreaEffectCloud(harness.mcLevel, 4.5, 10.0, 2.5).apply { radius = 1.0f }
        harness.mcLevel.add(breath)
        assertTrue(DragonOrbit.isBreathHazard(harness.body.level, Vec3(4.5, 10.0, 2.5)))
        assertNotNull(DragonOrbit.safeDodgeStand(harness.body.level, ranked.first().site))

        harness.give(Items.OBSIDIAN, 3)
        repeat(6) { harness.give(Blocks.BED.white().asItem(), 1) }

        val result = harness.run(maxTicks = 600) { autonomousZeroCycle(radius = 32, timeoutTicks = 400) }
        val defeated = assertIs<DragonResult.Defeated>(result)
        assertTrue(
            defeated.bedsUsed in 5..6,
            "autonomous zero-cycle should kill dragon in 5 beds (got ${defeated.bedsUsed})",
        )
        assertEquals(0, harness.bedsDetonatedDuringIFrames, "autonomous zero-cycle must never waste i-frames")
        logger.info(
            "BENCHMARK autonomous ZeroCycle (orbit pick + breath dodge, {} beds): {} ticks",
            defeated.bedsUsed,
            harness.totalTicks,
        )
    }

    @Test
    fun `SpeedrunPlanner plans Overworld and Nether splits without mining diamonds`() {
        val start = SpeedrunPlanner.plan(SpeedrunState())
        assertEquals(SpeedrunSplit.OVERWORLD_GEAR, start.split)
        assertEquals(SpeedrunGoal.Obtain(Step.Gather(Resource.LOGS, 6)), start.goal)

        val needFlint = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(
                    AgentItems.STONE_AXE to 1,
                    AgentItems.BUCKET to 1,
                    AgentItems.IRON_INGOT to 1,
                ),
            ),
        )
        assertEquals(SpeedrunSplit.OVERWORLD_GEAR, needFlint.split)
        assertEquals(SpeedrunGoal.Obtain(Step.Gather(Resource.GRAVEL, 8)), needFlint.goal)

        val needWater = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(
                    AgentItems.STONE_AXE to 1,
                    AgentItems.BUCKET to 1,
                    AgentItems.FLINT_AND_STEEL to 1,
                    AgentItems.COBBLESTONE to 16,
                ),
            ),
        )
        assertEquals(SpeedrunGoal.FillWater, needWater.goal)

        val castPortal = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(
                    AgentItems.STONE_AXE to 1,
                    AgentItems.WATER_BUCKET to 1,
                    AgentItems.FLINT_AND_STEEL to 1,
                    AgentItems.COBBLESTONE to 16,
                ),
                lavaPoolNear = true,
            ),
        )
        assertEquals(SpeedrunSplit.NETHER_PORTAL, castPortal.split)
        assertEquals(SpeedrunGoal.CastAndLightNetherPortal, castPortal.goal)

        val blazes = SpeedrunPlanner.plan(SpeedrunState(dimension = Level.NETHER))
        assertEquals(SpeedrunSplit.NETHER_RESOURCES, blazes.split)
        assertIs<SpeedrunGoal.HuntBlazes>(blazes.goal)

        val pearls = SpeedrunPlanner.plan(
            SpeedrunState(dimension = Level.NETHER, items = mapOf(AgentItems.BLAZE_ROD to 7)),
        )
        assertIs<SpeedrunGoal.BarterPiglins>(pearls.goal)

        val returnOverworld = SpeedrunPlanner.plan(
            SpeedrunState(
                dimension = Level.NETHER,
                items = mapOf(AgentItems.BLAZE_ROD to 7, AgentItems.ENDER_PEARL to 12),
            ),
        )
        assertEquals(SpeedrunGoal.ReturnToOverworld, returnOverworld.goal)
    }

    @Test
    fun `SpeedrunPlanner plans Stronghold, End portal, and Dragon splits`() {
        val craftPowder = SpeedrunPlanner.plan(
            SpeedrunState(items = mapOf(AgentItems.BLAZE_ROD to 7, AgentItems.ENDER_PEARL to 12)),
        )
        assertEquals(SpeedrunSplit.CRAFT_EYES, craftPowder.split)
        val craftStep = assertIs<SpeedrunGoal.Obtain>(craftPowder.goal).step
        assertEquals(AgentItems.BLAZE_POWDER, assertIs<Step.Craft>(craftStep).recipe.result)

        val locate = SpeedrunPlanner.plan(SpeedrunState(items = mapOf(AgentItems.ENDER_EYE to 12)))
        assertEquals(SpeedrunSplit.STRONGHOLD_SEARCH, locate.split)
        assertEquals(SpeedrunGoal.LocateStronghold, locate.goal)

        val estimate = StrongholdEstimate(836.0, -492.0, 52, -31, 4.0, 12.0, 2)
        val travel = SpeedrunPlanner.plan(
            SpeedrunState(items = mapOf(AgentItems.ENDER_EYE to 12), strongholdEstimate = estimate),
        )
        assertEquals(SpeedrunGoal.TravelToStronghold(estimate), travel.goal)

        val fillPortal = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(AgentItems.ENDER_EYE to 12),
                strongholdEstimate = estimate,
                endPortalFound = true,
            ),
        )
        assertEquals(SpeedrunSplit.END_PORTAL, fillPortal.split)
        assertEquals(SpeedrunGoal.FillAndEnterEndPortal, fillPortal.goal)

        val fight = SpeedrunPlanner.plan(
            SpeedrunState(dimension = Level.END, items = mapOf(AgentItems.BEDS.first() to 5)),
        )
        assertEquals(SpeedrunSplit.ENDER_DRAGON, fight.split)
        assertEquals(SpeedrunGoal.FightDragon(useOneCycleBeds = true), fight.goal)

        val exitEnd = SpeedrunPlanner.plan(SpeedrunState(dimension = Level.END, dragonAlive = false))
        assertEquals(SpeedrunGoal.EnterReturnPortal, exitEnd.goal)

        val complete = SpeedrunPlanner.plan(SpeedrunState(dragonBeaten = true))
        assertEquals(SpeedrunSplit.COMPLETE, complete.split)
        assertEquals(SpeedrunGoal.Done, complete.goal)
    }
}
