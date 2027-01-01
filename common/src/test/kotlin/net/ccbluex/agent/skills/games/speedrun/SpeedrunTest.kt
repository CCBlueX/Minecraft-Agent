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
package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.Level
import net.minecraft.core.Direction
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.monster.skeleton.Skeleton
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BedPart
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class SpeedrunTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private val started = ArrayList<SpeedrunGoal>()
    private val dropped = LinkedHashMap<SpeedrunGoal, String>()
    private val listener = object : SpeedrunListener {
        override fun goalStarted(goal: SpeedrunGoal) {
            started += goal
        }

        override fun goalDropped(goal: SpeedrunGoal, reason: String) {
            dropped[goal] = reason
        }
    }
    private val logs = SpeedrunGoal.Obtain(Step.Gather(Resource.LOGS, 12))

    private fun meadow() = TestWorld().fill(-12, 0, -12, 12, 0, 12, Blocks.GRASS_BLOCK.defaultBlockState())

    private fun SpeedrunHarness.play(options: SpeedrunOptions, maxTicks: Int, eachTick: () -> Unit = {}): Speedrun {
        val run = Speedrun(options, listener)
        runGameMode(run, maxTicks) {
            eachTick()
            run.isOver
        }
        return run
    }

    @Test
    fun `death ends the round as lost`() {
        val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
        val run = harness.play(SpeedrunOptions(), 200) {
            if (harness.totalTicks == 20) harness.mcPlayer.health = 0f
        }
        assertEquals(listOf(false), harness.roundsEnded)
        assertTrue(run.isOver)
        assertFalse(run.isComplete)
    }

    @Test
    fun `a body taken away dead ends the round as lost, a stopped one does not`() {
        for (dies in listOf(true, false)) {
            val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
            harness.agent.game = Speedrun()
            harness.agent.tick()
            if (dies) harness.mcPlayer.health = 0f
            harness.agent.game = null
            assertEquals(if (dies) listOf(false) else emptyList(), harness.roundsEnded)
        }
    }

    @Test
    fun `the time limit ends the round as lost`() {
        val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
        val options = SpeedrunOptions(maxRunTicks = 50).withTickedSkill(SpeedrunSplit.OVERWORLD_GEAR) { _, _ -> null }
        harness.play(options, 200)
        assertEquals(listOf(false), harness.roundsEnded)
        assertEquals(51, harness.totalTicks)
    }

    @Test
    fun `a goal is dropped with its reason after the last attempt and the run ends with none left`() {
        val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
        val options = SpeedrunOptions(maxAttempts = 2)
            .withPlanner { listOf(SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, logs)) }
            .withSkill(SpeedrunSplit.OVERWORLD_GEAR) { _, _ -> GoalResult.Failed("no tree") }
        harness.play(options, 200)
        assertEquals(listOf<SpeedrunGoal>(logs, logs), started)
        assertEquals("no tree", dropped[logs])
        assertEquals(listOf(false), harness.roundsEnded)
    }

    @Test
    fun `a goal with nothing to show is dropped when its time is up`() {
        val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
        val options = SpeedrunOptions(maxGoalTicks = 30)
            .withPlanner { listOf(SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, logs)) }
            .withTickedSkill(SpeedrunSplit.OVERWORLD_GEAR) { _, _ -> null }
        harness.play(options, 200)
        assertNotNull(dropped[logs])
        assertTrue(harness.totalTicks < 50)
    }

    @Test
    fun `a goal that keeps reaching new ground has time`() {
        val world = TestWorld().fill(-4, 0, -4, 100, 0, 4, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        val far = SpeedrunSkill { agent, _ ->
            agent.goTo(Vec3(90.5, 1.0, 0.5), 1.0)
            GoalResult.Failed("there")
        }
        val options = SpeedrunOptions(maxGoalTicks = 260)
            .withPlanner { listOf(SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, logs)) }
            .withSkill(SpeedrunSplit.OVERWORLD_GEAR, far)
        harness.play(options, 1_000)
        assertEquals("there", dropped[logs])
    }

    @Test
    fun `a village with two beds and a golem left is visited once`() {
        val world = meadow()
        for (z in listOf(3, 5)) {
            val bed = Blocks.BED.white().defaultBlockState().setValue(BedBlock.FACING, Direction.EAST)
            world.set(3, 1, z, bed.setValue(BedBlock.PART, BedPart.FOOT))
            world.set(4, 1, z, bed.setValue(BedBlock.PART, BedPart.HEAD))
        }
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        val golem = IronGolem(EntityTypes.IRON_GOLEM, harness.mcLevel).apply { setPos(8.5, 1.0, 0.5) }
        harness.registerIronGolem(golem)
        harness.play(SpeedrunOptions(maxRunTicks = 1500), 2000)
        assertTrue(golem.isAlive)
        assertEquals(1, started.count { it is SpeedrunGoal.LootVillage })
        assertTrue(started.any { it !is SpeedrunGoal.Place })
    }

    @Test
    fun `shuts itself in from a skeleton that shoots from afar`() {
        val world = TestWorld().fill(-12, -6, -12, 12, 0, 12, Blocks.STONE.defaultBlockState())
        for ((distance, shelters) in listOf(11.0 to 1, 4.0 to 0)) {
            val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
            harness.give(Items.STONE_PICKAXE)
            harness.give(Items.STONE_SWORD)
            harness.give(Items.COBBLESTONE, 32)
            harness.mcLevel.add(Skeleton(EntityTypes.SKELETON, harness.mcLevel).apply { setPos(distance, 1.0, 0.5) })
            harness.play(SpeedrunOptions(), 60) { harness.mcPlayer.hurtTime = 10 }
            assertEquals(shelters, harness.steps.count { it == "shutting itself in to heal" }, "$distance blocks off")
        }
    }

    @Test
    fun `walks up to the fortress it found from afar`() {
        val world = TestWorld().fill(-8, 0, -4, 60, 0, 4, Blocks.NETHERRACK.defaultBlockState())
            .fill(61, 0, -2, 66, 0, 2, Blocks.NETHER_BRICKS.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), Level.NETHER)
        harness.play(SpeedrunOptions(), 400)
        assertTrue(started.any { it is SpeedrunGoal.HuntBlazes })
    }

    @Test
    fun `a host adds to the plan, plays a split itself and leads to a known structure`() {
        val harness = SpeedrunHarness(meadow(), BlockPos(0, 1, 0))
        val village = KnownStructure(StructureKind.VILLAGE, BlockPos(90, 0, 9))
        val played = ArrayList<SpeedrunGoal>()
        val options = SpeedrunOptions(maxAttempts = 1)
            .withStructures(StructureLocator.of(listOf(village)))
            .withPlanner { state -> listOf(SpeedrunStep(SpeedrunSplit.NETHER_PORTAL, SpeedrunGoal.FillWater)) +
                SpeedrunPlanner.ANY_PERCENT.plan(state) }
            .withSkill(SpeedrunSplit.NETHER_PORTAL) { _, goal -> GoalResult.Failed("dry").also { played += goal } }
            .withSkill(SpeedrunSplit.OVERWORLD_GEAR) { _, goal -> GoalResult.Failed("busy").also { played += goal } }
        harness.play(options, 200)
        assertEquals(
            listOf(
                SpeedrunGoal.FillWater, SpeedrunGoal.VisitStructure(StructureKind.VILLAGE, village.pos), logs,
                SpeedrunGoal.Explore,
            ),
            played,
        )
        assertEquals(played.toSet(), dropped.keys)
    }
}
