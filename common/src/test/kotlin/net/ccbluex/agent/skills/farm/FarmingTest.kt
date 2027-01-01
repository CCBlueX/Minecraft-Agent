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

package net.ccbluex.agent.skills.farm

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import java.lang.reflect.Proxy
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * @agent gemini-4-neon
 */
class FarmingTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `fertilize failure does not skip harvest when the crop becomes ripe`() {
        val world = TestWorld.flat()
            .set(2, 0, 2, Blocks.FARMLAND.defaultBlockState())
            .set(2, 1, 2, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, CropBlock.MAX_AGE))
        val agent = testAgent(world, BlockPos(0, 1, 2))
        val pos = BlockPos(2, 1, 2)
        val farm = Farm(area = AABB(0.0, 0.0, 0.0, 5.0, 4.0, 5.0))
        val skipped = setOf(Work.Fertilize(pos).key)

        val work = agent.nextWork(farm, skipped, canFertilize = true)

        assertEquals(Work.Harvest(pos), work)
    }

    @Test
    fun `waterSpot is skipped when walking is disabled`() {
        val world = TestWorld.flat()
            .set(2, 1, 2, Blocks.DIRT.defaultBlockState())
            .set(1, 1, 2, Blocks.STONE.defaultBlockState())
            .set(3, 1, 2, Blocks.STONE.defaultBlockState())
            .set(2, 1, 1, Blocks.STONE.defaultBlockState())
            .set(2, 1, 3, Blocks.STONE.defaultBlockState())
        val agent = testAgent(world, BlockPos(0, 1, 0)) { mcPlayer ->
            mcPlayer.inventory.setItem(0, ItemStack(Items.WATER_BUCKET, 1))
        }
        val farm = Farm(area = AABB(1.0, 1.0, 1.0, 4.0, 2.0, 4.0), canHydrate = true, canWalk = false)

        val noWalk = agent.nextWork(farm, emptySet(), canFertilize = false)
        assertFalse(noWalk is Work.Water)

        val withWalk = agent.nextWork(farm.copy(canWalk = true), emptySet(), canFertilize = false)
        assertIs<Work.Water>(withWalk)
    }

    @Test
    fun `hasRipeCrop detects mature crops and ignores immature ones`() {
        val world = TestWorld.flat()
            .set(3, 0, 0, Blocks.FARMLAND.defaultBlockState())
            .set(3, 1, 0, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 2))
        val agent = testAgent(world, BlockPos(0, 1, 0))

        assertFalse(agent.hasRipeCrop(range = 8))

        world.set(3, 1, 0, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, CropBlock.MAX_AGE))
        assertTrue(agent.hasRipeCrop(range = 8))
    }

    private fun testAgent(
        world: TestWorld,
        feet: BlockPos,
        configure: (McPlayer) -> Unit = {},
    ): Agent {
        val level = TestLevel(world)
        val player = level.player(TestWorld.feet(feet.x, feet.y, feet.z))
        configure(player)
        val base = TestBody(player)
        val body = Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "getLevel" -> level.toAgent()
                method.name == "getPlayer" -> player.toAgent()
                method.name == "getPlayers" -> listOf<Player>(player.toAgent())
                method.declaringClass.isAssignableFrom(TestBody::class.java) ->
                    method.invoke(base, *(args ?: emptyArray()))
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as AgentBody
        return Agent(body, Navigator(body), Skills())
    }
}
