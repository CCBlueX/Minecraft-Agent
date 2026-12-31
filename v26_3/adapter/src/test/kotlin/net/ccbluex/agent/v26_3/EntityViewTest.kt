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

package net.ccbluex.agent.v26_3

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Where a player is and looks by what the server knows of it.
 */
class EntityViewTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val feet = TestWorld.feet(0, 1, 0)

    @Test
    fun `a client knows where others are before it has moved them there`() {
        val sent = TestWorld.feet(3, 1, 0)
        val player = TestLevel(TestWorld.flat(), isClientSide = true).player(feet, yRot = 30f)
        player.syncPacketPositionCodec(sent.x, sent.y, sent.z)
        player.moveOrInterpolateTo(sent.toMinecraft(), 60f, 12f)
        player.lerpHeadTo(90f, 3)

        val view = player.toAgent()
        assertEquals(feet, view.position())
        assertEquals(sent, view.serverPosition)
        assertEquals(ViewRotation(90f, 12f), view.serverRotation)
    }

    @Test
    fun `a client knows by the way it went what the server saw it move`() {
        val player = TestLevel(TestWorld.flat(), isClientSide = true).player(feet)
        player.baseTick()
        player.setPos(player.position().add(0.28, 0.0, 0.0))
        player.setDeltaMovement(0.15, -0.0784, 0.0)
        player.baseTick()

        assertEquals(0.0, player.toAgent().knownMovement.distanceTo(Vec3(0.28, 0.0, 0.0)), 1.0E-9)
    }

    @Test
    fun `a server has them where they are`() {
        val player = TestLevel(TestWorld.flat()).player(feet, yRot = 30f)
        player.syncPacketPositionCodec(3.5, 1.0, 0.5)
        player.yHeadRot = 90f

        val view = player.toAgent()
        assertEquals(feet, view.serverPosition)
        assertEquals(ViewRotation(30f, 0f), view.serverRotation)
    }
}
