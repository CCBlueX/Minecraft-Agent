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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
class FlatMotionTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `a player runs as far as its simulation`() {
        for (floor in listOf(Blocks.STONE, Blocks.ICE)) {
            for (isSprinting in listOf(true, false)) assertSimulated(floor, height = 64.0, isSprinting)
        }
    }

    @Test
    fun `a player in the air steers as its simulation`() {
        for (isSprinting in listOf(true, false)) assertSimulated(Blocks.STONE, height = 90.0, isSprinting)
    }

    private fun assertSimulated(floor: Block, height: Double, isSprinting: Boolean) {
        val world = TestWorld().fill(-20, 63, -20, 20, 63, 20, floor.defaultBlockState())
        val start = Vec3(0.5, height, 0.5)
        val isAirborne = height > 64.0
        val player = TestLevel(world).playerNamed("Me", start).apply {
            setOnGround(!isAirborne)
            deltaMovement = PlayerMotion.RESTING.add(0.0, 0.0, 0.15).toMinecraft()
        }.toAgent()
        val motion = PlayerMotion(world.terrain(), MotionTraits.capture(player))
        motion.reset(start, player.deltaMovement, player.onGround(), isSprinting)
        val flat = FlatMotion(player, isSprinting)
        var z = start.z
        repeat(10) {
            motion.tick(yRot = 0f, forward = 1, strafe = 0, jump = false, sprint = isSprinting, sneak = false)
            z += flat.tick(Vec3(0.0, 0.0, 1.0), isAirborne).z
            assertEquals(motion.z, z, 1e-3, "$floor, sprinting $isSprinting, tick $it")
        }
    }
}
