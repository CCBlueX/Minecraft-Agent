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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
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
import net.ccbluex.agent.world.entity.Player
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests exterior face slab detection and deduplication reset in [Contacts].
 *
 * @agent gemini-4-neon
 */
internal class ContactsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `contacts notifies once per exterior touched face slab and resets cleanly`() {
        val world = TestWorld.flat()
            .set(1, 1, 0, TestWorld.STONE)
        val handle = TestLevel(world).player(Vec3(0.6995, 1.0, 0.5))
        val base = handle.toAgent()
        val flyingPlayer = object : Player by base {
            override val isFallFlying = true
            override val horizontalCollision = true
            override val verticalCollision = true
            override val verticalCollisionBelow = true
        }
        val body = object : Body by TestBody(handle) {
            override val player: Player = flyingPlayer
        }
        val touches = ArrayList<Pair<BlockPos, Direction>>()
        val listener = object : Listener {
            override fun touched(pos: BlockPos, direction: Direction) {
                touches += pos to direction
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(listener),
            options = { Options() },
            listener = listener,
            logger = LoggerFactory.getLogger("Test"),
        )
        val contacts = Contacts(context)

        contacts.tick()
        assertEquals(listOf(BlockPos(0, 0, 0) to Direction.DOWN, BlockPos(1, 1, 0) to Direction.EAST), touches)

        contacts.tick()
        assertEquals(2, touches.size)

        contacts.reset()
        contacts.tick()
        assertEquals(4, touches.size)
    }
}
