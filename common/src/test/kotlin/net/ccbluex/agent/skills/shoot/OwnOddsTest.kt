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

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * How likely arrows hit a runner by what is expected of it.
 */
class OwnOddsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `an arrow shot as aimed hits as likely as the aim says, however late it leaves`() {
        val world = TestWorld.flat()
        val launch = launch(world)
        val points = Movement.runner().apply { pos = TestWorld.feet(-3, 1, 20) }.aimPoints(world, launch.eye)
        for (lead in listOf(0.0, 5.0)) {
            val aim = assertNotNull(OwnOdds(points, lead).aim(launch, Clearance.ANY))
            assertEquals(aim.hitChance, aim.odds.hitChance(launch, aim.flight), 0.05, "$lead ticks later")
        }
    }
}
