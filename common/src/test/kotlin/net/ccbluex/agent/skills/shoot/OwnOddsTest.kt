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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Sample
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull

/**
 * Where arrows go by what is expected of a player, and how likely they hit it.
 */
class OwnOddsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val TARGET = TestWorld.feet(0, 1, 20)
    }

    private fun aim(movement: Movement, height: Double = 1.8, world: TestWorld = TestWorld.flat()): Aim {
        val launch = launch(world)
        val points = movement.apply { pos = TARGET }.aimPoints(world, launch.eye, height = height)
        return assertNotNull(OwnOdds(points, lead = 0.0).aim(launch, Clearance.CLEAR))
    }

    /**
     * Where the arrow gets to, seen from the feet of the player.
     */
    private fun Aim.arrival(): Vec3 = launch.arrivalOf(flight).subtract(TARGET)

    @Test
    fun `the middle of the body is aimed at, a little above it when it stands upright`() {
        val sneaking = Movement().apply { flags = Sample.ON_GROUND or Sample.SNEAKING }
        val eating = Movement().apply { flags = Sample.ON_GROUND or Sample.USING_ITEM }
        assertEquals(1.0, aim(Movement()).arrival().y, 0.01)
        assertEquals(0.9, aim(eating).arrival().y, 0.01)
        assertEquals(0.75, aim(sneaking, height = 1.5).arrival().y, 0.01)
        assertEquals(0.3, aim(eating, height = 0.6).arrival().y, 0.01)
    }

    @Test
    fun `an arrow goes past a post in front of the body`() {
        val post = TestWorld.flat().fill(0, 1, 19, 0, 3, 19, Blocks.OAK_FENCE.defaultBlockState())
        assertEquals(0.0, aim(Movement()).arrival().x, 0.01)
        assertEquals(0.2, abs(aim(Movement(), world = post).arrival().x), 0.03)
    }

    @Test
    fun `an arrow shot as aimed hits as likely as the aim says, however late it leaves`() {
        val world = TestWorld.flat()
        val launch = launch(world)
        for ((height, lead) in listOf(1.8 to 0.0, 1.8 to 5.0, 0.6 to 0.0)) {
            val points = Movement.runner().apply { pos = TARGET }.aimPoints(world, launch.eye, height = height)
            val aim = assertNotNull(OwnOdds(points, lead).aim(launch, Clearance.ANY))
            assertEquals(aim.hitChance, aim.odds.hitChance(launch, aim.flight), 0.05, "$lead ticks later")
        }
    }
}
