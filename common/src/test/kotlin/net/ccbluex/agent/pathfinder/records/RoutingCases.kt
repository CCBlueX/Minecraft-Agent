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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.STONE
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.TestWorld.Companion.flat
import net.ccbluex.agent.pathfinder.WalkRoutingTest
import net.ccbluex.agent.pathfinder.walk.Costs
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.block.state.properties.SlabType

/**
 * The searches of [WalkRoutingTest] in its order, in the middle of its worlds.
 *
 * @agent claude-opus-5-6
 */
@Suppress("TooManyFunctions")
internal class RoutingCases {

    private val cases = ArrayList<Case>()
    private val breaking = Walker(canBreak = true)
    private val placing = Walker(canPlace = true)

    private fun add(name: String, world: TestWorld, start: Vec3, goal: BlockPos, walker: Walker = Walker()) {
        cases += Case(name, scene(world), start, Goal.Blocks(listOf(goal)), walker)
    }

    private fun scene(world: TestWorld, reach: Int = 16) =
        Scene(world, BlockPos(-reach, -40, -22), BlockPos(reach, 12, 22))

    fun all(): List<Case> {
        plain()
        drops()
        gaps()
        digging()
        containers()
        pillars()
        climbing()
        detours()
        tightSpots()
        water()
        floors()
        doors()
        return cases
    }

    private fun plain() {
        val walled = flat().fill(5, 1, -5, 5, 2, 5)
        add("wall_around", walled, feet(0, 1, 0), BlockPos(10, 1, 0))
        add("step_up", flat().fill(3, 1, -40, 40, 1, 40), feet(0, 1, 0), BlockPos(10, 2, 0))
    }

    private fun drops() {
        fun cliff(height: Int) = flat().fill(-40, 1, -40, 0, height, 40)
        val below = BlockPos(5, 1, 0)
        add("drop_three", cliff(3), feet(-2, 4, 0), below)
        add("drop_five", cliff(5), feet(-2, 6, 0), below)
        add("drop_four_health_12", cliff(4), feet(-2, 5, 0), below, Walker(health = 12f))
        add("drop_four_health_11", cliff(4), feet(-2, 5, 0), below, Walker(health = 11f))
        val stairs = cliff(4).fill(1, 1, 3, 1, 3, 3).fill(2, 1, 3, 2, 2, 3).fill(3, 1, 3, 3, 1, 3)
        add("drop_by_stairs", stairs, feet(-2, 5, 0), below, Walker(health = 20f))
        val wet = cliff(5).fill(1, 1, -40, 3, 1, 40, Blocks.WATER.defaultBlockState())
        add("drop_into_water", wet, feet(-2, 6, 0), BlockPos(6, 1, 0))
    }

    private fun gaps() {
        val jumping = Walker(canParkour = true)
        val deadly = flat().fill(3, 0, -40, 4, 0, 40, AIR)
        add("gap_over_void_parkour", deadly, feet(0, 1, 0), BlockPos(8, 1, 0), jumping)
        val shallow = deadly.fill(3, -2, -40, 4, -2, 40)
        add("gap_parkour", shallow, feet(0, 1, 0), BlockPos(8, 1, 0), jumping)
        add("gap_no_parkour", shallow, feet(0, 1, 0), BlockPos(8, 1, 0))
        val wide = flat().fill(3, 0, -40, 5, 0, 40, AIR)
        add("gap_place", wide, feet(0, 1, 0), BlockPos(8, 1, 0), placing)
        add("gap_no_place", wide, feet(0, 1, 0), BlockPos(8, 1, 0))
        val reserved = (3..5).flatMap { x -> (-1..1).map { z -> BlockPos(x, 0, z) } }
        add("gap_reserved", wide, feet(0, 1, 0), BlockPos(8, 1, 0), Walker(canPlace = true, reserved = reserved))
    }

    private fun digging() {
        val wall = flat().fill(5, 1, -40, 5, 10, 40)
        val beyond = BlockPos(10, 1, 0)
        add("wall_break", wall, feet(0, 1, 0), beyond, breaking)
        add("wall_no_break", wall, feet(0, 1, 0), beyond)
        val refused = listOf(BlockPos(5, 1, 0), BlockPos(5, 2, 0))
        add("wall_unbreakable", wall, feet(0, 1, 0), beyond, Walker(canBreak = true, unbreakable = refused))
        val shelter = TestWorld().fill(-20, -10, -20, 20, 0, 20).fill(0, -2, 0, 0, -1, 0, AIR)
        add("shelter_break", shelter, feet(0, -2, 0), beyond, breaking)
        add("shelter_both", shelter, feet(0, -2, 0), beyond, Walker(canBreak = true, canPlace = true))
        val hill = flat().fill(-3, 1, -3, 3, 5, 3)
        add("dig_down", hill, feet(0, 6, 0), BlockPos(0, 2, 0), breaking)
        val floor = Walker(canBreak = true, unbreakable = listOf(BlockPos(0, 5, 0)))
        add("dig_down_unbreakable", hill, feet(0, 6, 0), BlockPos(0, 2, 0), floor)
        val gravel = flat().fill(5, 1, -40, 5, 2, 40).fill(5, 3, -40, 5, 3, 40, Blocks.GRAVEL.defaultBlockState())
        add("wall_below_gravel", gravel, feet(0, 1, 0), beyond, breaking)
    }

    private fun containers() {
        val composter = Blocks.COMPOSTER.defaultBlockState()
        val rim = flat().fill(-3, 0, -40, -1, 0, 40, AIR).set(0, 1, 0, composter)
        add("composter_rim", rim, Vec3(0.5, 1.125, 0.5), BlockPos(-4, 1, 0), placing)
        val beside = flat().fill(0, 1, 0, 0, 2, 0).set(1, 1, 0, composter)
        add("composter_beside", beside, feet(0, 3, 0), BlockPos(3, 1, 0))
        val hopper = flat().set(0, 1, 0, Blocks.HOPPER.defaultBlockState())
        add("hopper_rim", hopper, Vec3(0.5, 1.6875, 0.5), BlockPos(4, 1, 0))
    }

    private fun pillars() {
        val bridge = flat().fill(0, 8, -1, 4, 8, 1).set(5, 8, 0, STONE)
        add("bridge_corner", bridge, Vec3(6.29, 9.0, 1.29), BlockPos(9, 9, 0), placing)
        val cliff = flat().fill(3, 1, -40, 40, 3, 40)
        add("cliff_pillar", cliff, feet(0, 1, 0), BlockPos(6, 4, 0), placing)
        val quick = Walker(canPlace = true, bridgeTicks = Costs.NINJA_BRIDGE)
        add("cliff_quick_bridges", cliff, feet(0, 1, 0), BlockPos(4, 4, 0), quick)
        val rise = flat().fill(0, 8, -1, 2, 8, 1).fill(8, 11, -1, 10, 11, 1)
        add("rise_over_gap", rise, feet(1, 9, 0), BlockPos(9, 12, 0), quick)
    }

    private fun climbing() {
        fun ladder(facing: Direction) = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, facing)
        val shelf = flat().fill(-40, 1, 1, 40, 4, 3).fill(0, 1, 0, 0, 4, 0, ladder(Direction.NORTH))
        add("ladder_up", shelf, feet(0, 1, -3), BlockPos(0, 5, 2))
        val shaft = flat().fill(-3, 1, -3, 3, 5, 3).fill(0, 1, 0, 0, 5, 0, ladder(Direction.WEST))
            .fill(0, 1, -1, 0, 2, -1, AIR)
        add("ladder_shaft", shaft, feet(-2, 6, 0), BlockPos(0, 1, -1))
        val vine = flat().fill(0, 1, 0, 0, 4, 0, Blocks.VINE.defaultBlockState()).set(1, 4, 0, STONE)
        add("vine_jump", vine, feet(-3, 1, 0), BlockPos(1, 5, 0))
        add("vine_push", vine, feet(-3, 1, 0), BlockPos(1, 5, 0), Walker(jumpClimbs = false))
    }

    private fun detours() {
        val closed = flat().fill(8, 1, -2, 12, 3, 2).fill(10, 1, 0, 10, 2, 0, AIR)
        add("closed_in_goal", closed, feet(0, 1, 0), BlockPos(10, 1, 0))
        val line = Walker(avoid = (1..9).map { BlockPos(it, 1, 0) })
        add("avoid_line", flat(), feet(0, 1, 0), BlockPos(10, 1, 0), line)
        val gaps = flat().fill(5, 1, -40, 5, 2, 40).fill(5, 1, 0, 5, 2, 0, AIR).fill(5, 1, 15, 5, 2, 15, AIR)
        add("gap_near", gaps, feet(0, 1, 0), BlockPos(10, 1, 0))
        add("gap_avoided", gaps, feet(0, 1, 0), BlockPos(10, 1, 0), Walker(avoid = listOf(BlockPos(5, 1, 0))))
        val safe = Walker(canPlace = true, health = 20f, safeBridges = true)
        for (depth in listOf(3, 30)) {
            val ditch = TestWorld().fill(-40, -40, -40, 40, 0, 40).fill(5, 1 - depth, -40, 5, 0, 40, AIR)
                .fill(5, -40, 12, 5, 0, 12)
            add("safe_bridge_depth_$depth", ditch, feet(0, 1, 0), BlockPos(10, 1, 0), safe)
        }
    }

    private fun tightSpots() {
        val slab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
        val low = flat().fill(5, 1, -20, 5, 3, 20).set(5, 1, 0, AIR)
        add("one_block_gap", low, feet(0, 1, 0), BlockPos(10, 1, 0))
        add("crouch_gap", low.set(5, 2, 0, slab), feet(0, 1, 0), BlockPos(10, 1, 0))
        val bridge = flat().fill(-3, 10, -3, 0, 10, 3).fill(1, 10, 0, 8, 10, 0).fill(9, 10, -3, 12, 10, 3)
        add("narrow_bridge", bridge, feet(-2, 11, 0), BlockPos(11, 11, 0))
    }

    private fun water() {
        fun pools(length: Int): TestWorld {
            val water = Blocks.WATER.defaultBlockState()
            val west = -length / 2
            val east = west + length - 1
            return TestWorld().fill(-40, -6, -40, 40, 0, 40).fill(-1, 1, -40, 1, 4, 40)
                .fill(west - 5, -3, -2, west - 1, 0, 2, water).fill(east + 1, -3, -2, east + 5, 0, 2, water)
                .fill(west, -3, 0, east, -3, 0, water)
        }
        fun swim(name: String, world: TestWorld, start: Vec3, goal: BlockPos) {
            cases += Case(name, scene(world, reach = 26), start, Goal.Blocks(listOf(goal)))
        }
        swim("flooded_tunnel_8", pools(8), feet(-12, 1, 0), BlockPos(11, 1, 0))
        swim("flooded_tunnel_30", pools(30), feet(-23, 1, 0), BlockPos(22, 1, 0))
        val pockets = pools(30).set(-6, -2, 0, AIR).set(6, -2, 0, AIR)
        swim("flooded_tunnel_30_air_pockets", pockets, feet(-23, 1, 0), BlockPos(22, 1, 0))
    }

    private fun floors() {
        val farmland = Blocks.FARMLAND.defaultBlockState()
        val field = flat().fill(5, 0, -1, 7, 0, 1, farmland)
        val item = Goal.Near(Vec3(6.7, 0.9375, 0.8), 0.75)
        cases += Case("farmland_item", scene(field), feet(0, 1, 0), item, Walker(opensDoors = false))
        val across = BlockPos(10, 1, 0)
        add("plain", flat(), feet(0, 1, 0), across)
        add("soul_sand", flat().fill(3, 0, -2, 7, 0, 2, Blocks.SOUL_SAND.defaultBlockState()), feet(0, 1, 0), across)
        add("ice", flat().fill(3, 0, -2, 7, 0, 2, Blocks.ICE.defaultBlockState()), feet(0, 1, 0), across)
        for ((name, floor) in listOf("soul_sand_jump" to Blocks.SOUL_SAND, "honey_jump" to Blocks.HONEY_BLOCK)) {
            val world = flat().fill(-40, 0, -40, 2, 0, 40, floor.defaultBlockState())
                .fill(3, 1, -40, 40, 1, 40, farmland)
            add(name, world, Vec3(0.5, 0.875, 0.5), across)
        }
    }

    private fun doors() {
        fun TestWorld.door(block: Block) = apply {
            val lower = block.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST)
            set(5, 1, 0, lower).set(5, 2, 0, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
        }
        fun walled() = flat().fill(5, 1, -20, 5, 3, 20)
        val gate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.EAST)
        val wooden = walled().door(Blocks.OAK_DOOR).fill(8, 1, -20, 8, 3, 20).set(8, 1, 0, gate).set(8, 2, 0, AIR)
        add("door_and_gate", wooden, feet(0, 1, 0), BlockPos(12, 1, 0))
        add("iron_door", walled().door(Blocks.IRON_DOOR), feet(0, 1, 0), BlockPos(10, 1, 0))
        val trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState()
        add("trapdoor_floor", flat().set(5, 1, 0, trapdoor), feet(0, 1, 0), BlockPos(10, 1, 0))
        val wall = walled().set(5, 1, 0, AIR).set(5, 2, 0, trapdoor)
        add("trapdoor_wall", wall, feet(0, 1, 0), BlockPos(10, 1, 0))
    }
}
