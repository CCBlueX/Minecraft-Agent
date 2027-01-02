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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.Environment
import net.minecraft.resources.ResourceKey
import net.minecraft.world.attribute.BedRule
import net.minecraft.world.attribute.EnvironmentAttributeMap
import net.minecraft.world.attribute.EnvironmentAttributeSystem
import net.minecraft.world.attribute.EnvironmentAttributes
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a level tells of the place a player is in.
 *
 * @agent claude-opus-5-6
 */
class LevelViewTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun environment(level: TestLevel): Environment = level.toAgent().environment(BlockPos(0, 1, 0))

    private fun environment(type: ResourceKey<DimensionType>, isClientSide: Boolean): Environment =
        environment(TestLevel(TestWorld.flat(), isClientSide, type))

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `beds, anchors and water do what they do in each dimension`(isClientSide: Boolean) {
        assertEquals(Environment(true, false, false), environment(BuiltinDimensionTypes.OVERWORLD, isClientSide))
        assertEquals(Environment(false, true, true), environment(BuiltinDimensionTypes.NETHER, isClientSide))
        assertEquals(Environment(false, false, false), environment(BuiltinDimensionTypes.END, isClientSide))
    }

    @Test
    fun `a dimension of a data pack has rules of its own`() {
        val attributes = EnvironmentAttributeMap.builder()
            .set(EnvironmentAttributes.BED_RULE, BedRule.DESTROY_ON_USE)
            .set(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, true)
            .set(EnvironmentAttributes.WATER_EVAPORATES, true)
            .build()
        val level = TestLevel(TestWorld.flat())
        level.attributes = EnvironmentAttributeSystem.builder().addConstantLayer(attributes).build()
        val nether = Environment(canSleep = false, respawnAnchorWorks = true, waterEvaporates = true)
        assertEquals(nether, environment(level))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a day takes as long as its clock`() {
        val level = TestLevel(TestWorld.flat())
        val ticks = listOf(1f, 0.5f, 3f, 0f).map { rate ->
            level.clockRate = rate
            level.toAgent().dayTicks
        }
        assertEquals(listOf(24_000, 48_000, 8_000, 0), ticks)
        val nether = TestLevel(TestWorld.flat(), dimension = BuiltinDimensionTypes.NETHER).toAgent()
        assertEquals(0 to false, nether.dayTicks to nether.isEvening)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `evening is a while before the dark`() {
        val level = TestLevel(TestWorld.flat())
        val hours = listOf(0L, 6_000L, 10_900L, 11_100L, 12_400L, 24_000L + 11_100L)
        val evenings = hours.filter { level.clockTicks = it; level.toAgent().isEvening }
        assertEquals(listOf(11_100L, 12_400L, 35_100L), evenings)
    }
}
