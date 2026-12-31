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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction as AgentDirection
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.Direction
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A walk opens a door in its way, looking straight ahead at it from the block before: at eye height the look meets the
 * upper half of the door, while the path names the lower one.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class BlockActionsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val door = BlockPos(2, 1, 0)

    private fun actions(open: Boolean): Pair<TestBody, BlockActions> {
        val lower = Blocks.OAK_DOOR.defaultBlockState()
            .setValue(DoorBlock.FACING, Direction.EAST)
            .setValue(DoorBlock.OPEN, open)
        val world = TestWorld.flat()
            .set(door.x, door.y, door.z, lower)
            .set(door.x, door.y + 1, door.z, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
        val body = TestBody(TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f))
        val actions = BlockActions(body.context())
        actions.open(door)
        return body to actions
    }

    @Test
    fun `a door is used through its upper half`() {
        val (body, actions) = actions(open = false)
        actions.tick()

        assertEquals(listOf(door.above()), body.used.map { it.blockPos })
    }

    @Test
    fun `an open door is not aimed at while the server confirms it`() {
        val (body, actions) = actions(open = true)
        actions.aim()

        assertNull(body.looked)
    }

    @Test
    fun `a dug block counts once the server keeps it broken, and one put back twice is left alone`() {
        val pos = BlockPos(2, 2, 0)
        val world = TestWorld.flat()
        val body = TestBody(TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f), canDestroy = true)
        val actions = BlockActions(body.context())
        val stone = Blocks.STONE.defaultBlockState()
        repeat(2) { time ->
            world.set(pos.x, pos.y, pos.z, stone)
            actions.mine(pos)
            actions.tick()
            world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
            actions.tick()
            assertTrue(actions.isDugUnconfirmed(pos))
            assertEquals(time == 1, actions.answer(pos, stone.toAgent()))
            assertFalse(actions.isDugUnconfirmed(pos))
            actions.idle()
        }
        assertTrue(pos.asLong() in actions.unbreakable)
    }

    @Test
    fun `failed startDestroy does not mark block as digging or unconfirmed`() {
        val pos = BlockPos(2, 2, 0)
        val world = TestWorld.flat().set(pos.x, pos.y, pos.z, Blocks.STONE.defaultBlockState())
        val body = TestBody(TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f), canDestroy = false)
        val actions = BlockActions(body.context())
        actions.mine(pos)
        actions.tick()
        assertFalse(actions.isDugUnconfirmed(pos))
        assertNull(actions.breakRefused())
    }

    @Test
    fun `fast break records dug immediately for server rejection tracking`() {
        val pos = BlockPos(2, 2, 0)
        val stone = Blocks.STONE.defaultBlockState()
        val world = TestWorld.flat().set(pos.x, pos.y, pos.z, stone)
        val player = TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f)
        val base = TestBody(player, canDestroy = true)
        val instantBody = object : Body by base {
            override fun startDestroy(pos: BlockPos, face: AgentDirection): Boolean {
                world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
                return true
            }
        }
        val actions = BlockActions(
            NavigationContext(
                body = instantBody,
                route = RouteReport(Listener.NONE),
                options = { Options() },
                listener = Listener.NONE,
                logger = LoggerFactory.getLogger("Test"),
            ),
        )
        actions.mine(pos)
        actions.tick()
        assertTrue(actions.isDugUnconfirmed(pos))
        assertFalse(actions.answer(pos, stone.toAgent()))
        world.set(pos.x, pos.y, pos.z, stone)
        actions.mine(pos)
        actions.tick()
        assertTrue(actions.answer(pos, stone.toAgent()))
        assertTrue(pos.asLong() in actions.unbreakable)
    }

    @Test
    fun `breakRefused clears active digging and calls stopDestroy`() {
        val pos = BlockPos(2, 2, 0)
        val world = TestWorld.flat().set(pos.x, pos.y, pos.z, Blocks.STONE.defaultBlockState())
        val body = TestBody(TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f), canDestroy = true)
        val actions = BlockActions(body.context())
        actions.mine(pos)
        actions.tick()
        assertTrue(actions.isDugUnconfirmed(pos))

        assertEquals(pos, actions.breakRefused())
        assertEquals(1, body.stopDestroyCalls)
        assertFalse(actions.isDugUnconfirmed(pos))
        assertTrue(pos.asLong() in actions.unbreakable)
    }

    @Test
    fun `place skips click when target block is no longer replaceable`() {
        val pos = BlockPos(2, 1, 0)
        val world = TestWorld.flat().set(3, 1, 0, Blocks.STONE.defaultBlockState())
        val player = TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f)
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 16))
        val body = TestBody(player)
        val actions = BlockActions(body.context())
        actions.place(pos, ready = true)
        actions.aim()
        body.looked?.let {
            player.yRot = it.yRot
            player.xRot = it.xRot
        }
        world.set(pos.x, pos.y, pos.z, Blocks.STONE.defaultBlockState())
        actions.tick()
        assertTrue(body.used.isEmpty())
    }

    @Test
    fun `place skips click when selected slot no longer holds a placeable item`() {
        val pos = BlockPos(2, 1, 0)
        val world = TestWorld.flat().set(3, 1, 0, Blocks.STONE.defaultBlockState())
        val player = TestLevel(world).player(Vec3(1.2, 1.0, 0.5), -90f)
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 16))
        val body = TestBody(player)
        val actions = BlockActions(body.context())
        actions.place(pos, ready = true)
        actions.aim()
        body.looked?.let {
            player.yRot = it.yRot
            player.xRot = it.xRot
        }
        player.inventory.setItem(0, ItemStack.EMPTY)
        actions.tick()
        assertTrue(body.used.isEmpty())
    }
}
