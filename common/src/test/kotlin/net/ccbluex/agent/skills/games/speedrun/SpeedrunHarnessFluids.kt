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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.portal.PortalSite
import net.ccbluex.agent.world.block.BlockStateProperties as AgentBlockStateProperties
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.block.Fluid as AgentFluid
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties

/**
 * Places lava in [world] at [pos], turning it to obsidian when adjacent to water.
 *
 * @agent gemini-4-neon
 */
internal fun placeHarnessLava(world: TestWorld, pos: BlockPos) {
    val touchingWater = (listOf(Direction.UP) + Direction.Plane.HORIZONTAL).any { dir ->
        world.getBlockState(pos.relative(dir)).fluidState.type == AgentFluid.WATER
    }
    val state = if (touchingWater) Blocks.OBSIDIAN.defaultBlockState() else Blocks.LAVA.defaultBlockState()
    world.set(pos.x, pos.y, pos.z, state)
    val above = pos.above()
    if (state.`is`(Blocks.OBSIDIAN) && world.getBlockState(above).fluidState.type == AgentFluid.WATER) {
        spreadHarnessWaterHorizontally(world, above, remainingSteps = 7)
    }
}

/**
 * Attempts to ignite a complete Nether portal frame containing [clickedObsidian].
 *
 * @agent gemini-4-neon
 */
internal fun tryIgniteHarnessPortal(world: TestWorld, clickedObsidian: BlockPos): Boolean {
    val axes = listOf(Direction.EAST to Direction.SOUTH, Direction.SOUTH to Direction.EAST)
    for ((right, front) in axes) {
        for (colOffset in 1..2) {
            val origin = clickedObsidian.relative(right.opposite, colOffset)
            val site = PortalSite(origin, right, front)
            if (site.isFrameComplete(world) && site.interior.all { world.getBlockState(it).isAir }) {
                for (cell in site.interior) {
                    world.set(cell.x, cell.y, cell.z, Blocks.NETHER_PORTAL.defaultBlockState())
                }
                return true
            }
        }
    }
    return false
}

/**
 * Activates the 3x3 End portal interior when all 12 surrounding frames carry eyes.
 *
 * @agent gemini-4-neon
 */
internal fun tryActivateHarnessEndPortal(world: TestWorld, filledFrame: BlockPos) {
    val frames = ArrayList<BlockPos>()
    for (dx in -6..6) {
        for (dz in -6..6) {
            val pos = filledFrame.offset(dx, 0, dz)
            val state = world.getBlockState(pos)
            if (state.`is`(AgentBlocks.END_PORTAL_FRAME) &&
                state.getOptionalValue(AgentBlockStateProperties.EYE) == true
            ) {
                frames += pos
            }
        }
    }
    if (frames.size < 12) return
    val cx = frames.map { it.x }.average().toInt()
    val cy = filledFrame.y
    val cz = frames.map { it.z }.average().toInt()
    for (dx in -1..1) {
        for (dz in -1..1) {
            world.set(cx + dx, cy, cz + dz, Blocks.END_PORTAL.defaultBlockState())
        }
    }
}

/**
 * Propagates water flow downward or horizontally from a placed water [source].
 *
 * @agent gemini-4-neon
 */
internal fun spreadHarnessWater(world: TestWorld, source: BlockPos) {
    val below = source.below()
    if (world.getBlockState(below).canBeReplaced()) {
        flowHarnessWaterDown(world, below)
    }
    spreadHarnessWaterHorizontally(world, source, remainingSteps = 7)
}

/**
 * Clears flowing water blocks around a scooped water [source].
 *
 * @agent gemini-4-neon
 */
internal fun clearHarnessWaterFlow(world: TestWorld, source: BlockPos) {
    for (dx in -7..7) {
        for (dy in -6..1) {
            for (dz in -7..7) {
                val pos = source.offset(dx, dy, dz)
                val fluid = world.getBlockState(pos).fluidState
                if (fluid.type == AgentFluid.WATER && !fluid.isSource) {
                    world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
                }
            }
        }
    }
}

/**
 * Converts adjacent lava source blocks touching [waterPos] into obsidian.
 *
 * @agent gemini-4-neon
 */
internal fun convertHarnessAdjacentLava(world: TestWorld, waterPos: BlockPos) {
    val neighbors = listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL
    for (dir in neighbors) {
        val adj = waterPos.relative(dir)
        val state = world.getBlockState(adj)
        if (state.`is`(AgentBlocks.LAVA) && state.fluidState.isSource) {
            world.set(adj.x, adj.y, adj.z, Blocks.OBSIDIAN.defaultBlockState())
        }
    }
}

private fun spreadHarnessWaterHorizontally(world: TestWorld, origin: BlockPos, remainingSteps: Int) {
    if (remainingSteps <= 0) return
    val flowLevel = (8 - remainingSteps).coerceIn(1, 7)
    for (dir in waterSpreadDirections(world, origin)) {
        val side = origin.relative(dir)
        val sideState = world.getBlockState(side)
        if (!sideState.canBeReplaced() || sideState.fluidState.type == AgentFluid.WATER) continue
        val waterState = Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, flowLevel)
        world.set(side.x, side.y, side.z, waterState)
        convertHarnessAdjacentLava(world, side)
        if (world.getBlockState(side.below()).canBeReplaced()) {
            flowHarnessWaterDown(world, side.below())
        } else if (remainingSteps > 1) {
            spreadHarnessWaterHorizontally(world, side, remainingSteps - 1)
        }
    }
}

private fun waterSpreadDirections(world: TestWorld, origin: BlockPos): List<Direction> {
    var bestDist = Int.MAX_VALUE
    val best = ArrayList<Direction>()
    for (dir in Direction.Plane.HORIZONTAL) {
        val side = origin.relative(dir)
        if (!canWaterEnter(world, side)) continue
        val dist = waterHoleDistance(world, side, 0, dir.opposite)
        if (dist < bestDist) {
            bestDist = dist
            best.clear()
            best.add(dir)
        } else if (dist == bestDist) {
            best.add(dir)
        }
    }
    return best
}

private fun waterHoleDistance(world: TestWorld, pos: BlockPos, pass: Int, from: Direction): Int {
    if (world.getBlockState(pos.below()).canBeReplaced()) return pass
    if (pass >= 4) return 1000
    var best = 1000
    for (dir in Direction.Plane.HORIZONTAL) {
        if (dir == from) continue
        val next = pos.relative(dir)
        if (!canWaterEnter(world, next)) continue
        val dist = waterHoleDistance(world, next, pass + 1, dir.opposite)
        if (dist < best) best = dist
    }
    return best
}

private fun canWaterEnter(world: TestWorld, pos: BlockPos): Boolean {
    val state = world.getBlockState(pos)
    return state.canBeReplaced() && !(state.fluidState.type == AgentFluid.WATER && state.fluidState.isSource)
}

private fun flowHarnessWaterDown(world: TestWorld, start: BlockPos) {
    var cur = start
    repeat(8) {
        val state = world.getBlockState(cur)
        if (state.`is`(AgentBlocks.LAVA) && state.fluidState.isSource) {
            world.set(cur.x, cur.y, cur.z, Blocks.OBSIDIAN.defaultBlockState())
            return
        }
        if (!state.canBeReplaced()) return
        world.set(cur.x, cur.y, cur.z, Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, 8))
        convertHarnessAdjacentLava(world, cur)
        val below = cur.below()
        val belowState = world.getBlockState(below)
        if (belowState.`is`(AgentBlocks.LAVA) && belowState.fluidState.isSource) {
            world.set(below.x, below.y, below.z, Blocks.OBSIDIAN.defaultBlockState())
            return
        }
        if (!belowState.canBeReplaced()) {
            spreadHarnessWaterHorizontally(world, cur, remainingSteps = 7)
            return
        }
        cur = below
    }
}
