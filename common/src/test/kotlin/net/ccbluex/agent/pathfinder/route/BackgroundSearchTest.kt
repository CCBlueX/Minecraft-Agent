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

package net.ccbluex.agent.pathfinder.route

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.level.BlockRegion
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.level.block.state.BlockState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
class BackgroundSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val FREE_POLLS = 20
    }

    /**
     * Never done and, like the native one, without a look at its terrain.
     */
    private class Endless(override val readsAhead: Boolean) : Search<Nothing> {
        override fun advance() = Outcome.Searching
    }

    private val world = TestWorld.flat().set(3, 1, 3, Blocks.WHEAT.defaultBlockState())
    private val level = object : Level by TestLevel(world).toAgent() {
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
            world.snapshot()
    }
    private var starts = 0
    private val search = BackgroundSearch<Nothing>({ level }, ::Terrain, Runnable::run)

    private fun request(readsAhead: Boolean = true) = search.request("goal", BlockRegion(-20, -10, -20, 20, 10, 20)) {
        starts++
        Endless(readsAhead)
    }

    private fun change(pos: BlockPos, state: BlockState) {
        world.set(pos.x, pos.y, pos.z, state)
        search.blockChanged(pos)
    }

    private fun poll(times: Int) = repeat(times) { search.poll() }

    @Test
    fun `a changed block restarts a search that reads ahead`() {
        request()
        poll(FREE_POLLS)
        change(BlockPos(4, 1, 4), Blocks.STONE.defaultBlockState())
        poll(1)
        assertEquals(2, starts)
    }

    @Test
    fun `a change that alters no way goes unnoticed`() {
        request()
        poll(FREE_POLLS)
        change(BlockPos(3, 1, 3), Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 5))
        change(BlockPos(30, 1, 3), Blocks.STONE.defaultBlockState())
        poll(1)
        assertEquals(1, starts)
    }

    @Test
    fun `other searches restart only for blocks they looked at`() {
        request(readsAhead = false)
        poll(FREE_POLLS)
        change(BlockPos(4, 1, 4), Blocks.STONE.defaultBlockState())
        poll(1)
        assertEquals(1, starts)
    }

    @Test
    fun `each restart leaves more time where blocks change all the time`() {
        request()
        repeat(20 * FREE_POLLS) { tick ->
            change(BlockPos(4, 1, 4), (if (tick % 2 == 0) Blocks.STONE else Blocks.DIRT).defaultBlockState())
            poll(1)
        }
        assertEquals(5, starts)
    }
}
