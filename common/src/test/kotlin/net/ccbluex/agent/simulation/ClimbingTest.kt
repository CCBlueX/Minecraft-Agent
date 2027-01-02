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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.FluidState
import net.ccbluex.agent.world.block.Property
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.block.VoxelShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block is climbed when the tag of the game says so.
 *
 * @agent claude-opus-5-6
 */
class ClimbingTest {

    private companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        val ROPE = Rope("rope", isClimbable = true)
        val THREAD = Rope("thread", isClimbable = false)
    }

    /**
     * A block of a mod without a shape.
     */
    private class Rope(name: String, isClimbable: Boolean) : BlockState(Block.of("test:$name")) {

        init {
            block.define(
                defaultState = this, item = null, kinds = emptySet(),
                tags = { isClimbable && it == BlockTags.CLIMBABLE }, friction = 0.6f, speedFactor = 1f,
                jumpFactor = 1f, bounceRestitution = 0f, fallDistanceReduction = 0f,
            )
        }

        override val isAir get() = false
        override val fluidState get() = FluidState.EMPTY
        override fun getCollisionShape(level: BlockGetter, pos: BlockPos): VoxelShape = Shapes.empty()
        override fun getShape(level: BlockGetter, pos: BlockPos): VoxelShape = Shapes.empty()
        override fun getDestroySpeed(level: BlockGetter, pos: BlockPos) = 0f
        override fun canBeReplaced() = false
        override fun requiresCorrectToolForDrops() = false
        override fun hasBlockEntity() = false
        override fun isCollisionShapeFullBlock(level: BlockGetter, pos: BlockPos) = false
        override fun <T : Any> getOptionalValue(property: Property<T>): T? = null
        override fun <T : Any> setValue(property: Property<T>, value: T): BlockState = this
    }

    @Test
    fun `a rope of a mod is climbed, a thread is not`() {
        val heights = listOf(ROPE, THREAD).map { state ->
            val terrain = TestWorld.flat().fill(0, 1, 0, 0, 20, 0, state).terrain()
            assertEquals(state === ROPE, terrain.isClimbable(0, 1, 0))
            val motion = PlayerMotion(terrain)
            motion.reset(TestWorld.feet(0, 1, 0), PlayerMotion.RESTING, onGround = true)
            repeat(40) { motion.tick(0f, 0, 0, jump = true, sprint = false) }
            motion.y
        }
        assertTrue(heights[0] > 4.0 && heights[1] < 2.5, "$heights")
    }
}
