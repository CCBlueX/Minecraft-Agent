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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.skills.build

import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.world.block.Blocks
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import org.slf4j.helpers.NOPLogger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Water of a build where it lasts and where it is gone at once.
 *
 * @agent claude-opus-5-6
 */
class WaterBuildTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    /**
     * Whether a player with a water bucket is done within two seconds, and the cells it left.
     */
    private fun build(dimension: ResourceKey<DimensionType>): Pair<Boolean, Set<BlockPos>?> {
        val cell = BlockPos(2, 0, 0)
        val player = TestLevel(TestWorld.flat().set(2, 0, 0, TestWorld.AIR), dimension = dimension)
            .player(TestWorld.feet(0, 1, 0))
        player.inventory.setItem(0, ItemStack(Items.WATER_BUCKET))
        val body = TestAgentBody(player)
        val agent = Agent(body, Navigator(body), Skills())
        val scope = TickScope(NOPLogger.NOP_LOGGER)
        var left: Set<BlockPos>? = null
        scope.launch { left = agent.build(mapOf(cell to Blocks.WATER.defaultBlockState())).unbuilt }
        repeat(40) {
            body.turn()
            agent.tick()
            scope.tick()
        }
        return (left != null) to left
    }

    @Test
    fun `water is not tried where it evaporates`() {
        assertEquals(false to null, build(BuiltinDimensionTypes.OVERWORLD))
        assertEquals(true to setOf(BlockPos(2, 0, 0)), build(BuiltinDimensionTypes.NETHER))
    }
}
