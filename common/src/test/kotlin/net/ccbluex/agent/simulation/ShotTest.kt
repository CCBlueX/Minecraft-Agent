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
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.minecraft.world.item.BowItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The closed form of a flight, against the same flight tick by tick.
 *
 * @agent claude-opus-5-6
 */
class ShotTest {

    private companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        val WAY = Vec3(0.6, 0.4, -0.7)
    }

    private val shots = listOf(Shot(speed = 3.0), Shot.CROSSBOW, Shot.TRIDENT, Shot.PEARL)

    private fun fly(shot: Shot, ticks: Int): Pair<Vec3, Vec3> {
        var pos = Vec3.ZERO
        var velocity = WAY
        repeat(ticks) {
            if (shot.slowsFirst) velocity = slowed(shot, velocity)
            pos = pos.add(velocity)
            if (!shot.slowsFirst) velocity = slowed(shot, velocity)
        }
        return pos to velocity
    }

    private fun slowed(shot: Shot, velocity: Vec3): Vec3 {
        val gravity = Vec3(0.0, shot.gravity, 0.0)
        return if (shot.slowsFirst) {
            velocity.subtract(gravity).scale(shot.drag)
        } else {
            velocity.scale(shot.drag).subtract(gravity)
        }
    }

    @Test
    fun `a flight is where its ticks lead to, and is found from there`() {
        for (shot in shots) {
            for (ticks in listOf(1, 7, 30)) {
                val (pos, _) = fly(shot, ticks)
                val after = ticks.toDouble()
                val name = "${shot.speed} after $ticks ticks"
                assertEquals(0.0, shot.offsetAfter(after, WAY).distanceTo(pos), 1.0E-9, name)
                assertEquals(0.0, shot.velocityFor(pos, after).distanceTo(WAY), 1.0E-9, name)
            }
        }
    }

    @Test
    fun `it leaves a bow as fast as the game has it`() {
        for (ticks in 0..30) {
            val power = BowItem.getPowerForTime(ticks)
            assertEquals(if (power < 0.1f) null else power * 3.0, Shot.bow(ticks)?.speed, "after $ticks")
        }
    }
}
