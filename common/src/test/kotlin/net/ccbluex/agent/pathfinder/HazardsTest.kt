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

package net.ccbluex.agent.pathfinder

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.STONE
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.state.properties.SlabType
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Ways over blocks that hurt, and through cells only newer players fit in, are no ways.
 *
 * @agent claude-opus-5-6
 */
class HazardsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val MAGMA: BlockState get() = Blocks.MAGMA_BLOCK.defaultBlockState().toAgent()
        private val FIRE: BlockState get() = Blocks.FIRE.defaultBlockState().toAgent()
        private val LAVA: BlockState get() = Blocks.LAVA.defaultBlockState().toAgent()
        private val WATER: BlockState get() = Blocks.WATER.defaultBlockState().toAgent()
    }

    private fun Searcher.isReached(
        world: TestWorld,
        goal: BlockPos,
        abilities: WalkAbilities = walkAbilities(canParkour = true, riskyJumps = true),
    ): Boolean {
        val limits = Limits(64.0, maxVisitedNodes = 20_000, maxComputeNanos = Long.MAX_VALUE)
        val result = search(terrain(world), feet(0, 1, 0), BlockDestination(listOf(goal)), abilities, limits)
            .advanceToEnd()
        return (result as? Outcome.Found)?.value?.canReach == true
    }

    private fun expect(vararg expected: Pair<BlockState, Boolean>, isReached: (BlockState) -> Boolean) {
        assertEquals(expected.toMap(), expected.associate { (state) -> state to isReached(state) })
    }

    @ParameterizedTest
    @EnumSource
    fun `takes off from harmless blocks only`(searcher: Searcher) {
        expect(STONE to true, MAGMA to false, AIR to false) { floor ->
            val world = TestWorld().fill(0, 0, 0, 0, 0, 0).fill(1, 0, 0, 2, 0, 0, floor).fill(5, 1, 0, 5, 1, 0)
            searcher.isReached(world, BlockPos(5, 2, 0))
        }
    }

    @ParameterizedTest
    @EnumSource
    fun `runs up over harmless blocks only`(searcher: Searcher) {
        expect(STONE to true, MAGMA to false, AIR to false) { searcher.isReached(runUp(it, 2), BlockPos(5, 1, 2)) }
        expect(STONE to true, MAGMA to true, AIR to true) { searcher.isReached(runUp(it, 0), BlockPos(5, 1, 0)) }
    }

    /**
     * A gap with [floor] behind the block jumped from; only the longer way [aside] needs a run-up over it.
     */
    private fun runUp(floor: BlockState, aside: Int) =
        TestWorld().fill(-8, 0, -3, -1, 0, 0, floor).fill(0, 0, 0, 0, 0, 0).fill(5, 0, aside, 5, 0, aside)

    @ParameterizedTest
    @EnumSource
    fun `jumps through no hazard`(searcher: Searcher) {
        expect(AIR to true, FIRE to false, LAVA to false) { between ->
            val world = TestWorld().fill(0, 0, 0, 0, 0, 0).fill(3, 0, 0, 3, 0, 0).fill(2, 1, 0, 2, 4, 0, between)
            searcher.isReached(world, BlockPos(3, 1, 0))
        }
    }

    @ParameterizedTest
    @EnumSource
    fun `falls as deep as there is a number for are taken`(searcher: Searcher) {
        val world = TestWorld().fill(0, 0, 0, 0, 0, 0).fill(1, -30, 0, 1, -30, 0)
        val abilities = walkAbilities(safeFall = Int.MAX_VALUE, health = Float.MAX_VALUE, canParkour = true)
        assertTrue(searcher.isReached(world, BlockPos(1, -29, 0), abilities))
    }

    @Test
    fun `only newer players fit where the body is low`() {
        val slab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
        val wall = TestWorld().fill(0, 0, 0, 10, 0, 0).fill(5, 2, 0, 5, 4, 0).set(5, 2, 0, slab)
        val tunnel = TestWorld().fill(0, 0, 0, 10, 0, 0).fill(-1, -2, -1, 11, -2, 1).fill(-1, -1, -1, 11, 4, 1)
            .fill(0, 1, 0, 10, 4, 0, AIR).fill(0, 0, 0, 0, 0, 0, STONE)
            .fill(1, 0, 0, 9, 0, 0, WATER).fill(1, -1, 0, 9, -1, 0, WATER).fill(4, 0, 0, 6, 4, 0, STONE)
        for (world in listOf(wall, tunnel)) {
            assertTrue(Searcher.KOTLIN.isReached(world, BlockPos(10, 1, 0)))
            world.mechanics = Mechanics.V1_8
            assertEquals(false, Searcher.KOTLIN.isReached(world, BlockPos(10, 1, 0)))
        }
    }
}
