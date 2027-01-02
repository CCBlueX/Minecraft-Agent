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
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.item.WindChargeItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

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

    private val shots = listOf(
        Shot(speed = 3.0),
        Shot.CROSSBOW,
        assertNotNull(Shot.trident()),
        Shot.pearl(Mechanics.MODERN),
        Shot.pearl(Mechanics.V1_8),
        Shot(speed = 3.0, drag = 1.0),
        Shot(speed = 1.5, gravity = 0.03, drag = 1.0, slowsFirst = true),
    )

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

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a flight is where its ticks lead to, and is found from there`() {
        for (shot in shots) {
            for (ticks in listOf(1, 7, 30)) {
                val (pos, velocity) = fly(shot, ticks)
                val after = ticks.toDouble()
                val name = "${shot.speed} drag ${shot.drag} after $ticks ticks"
                assertEquals(0.0, shot.offsetAfter(after, WAY).distanceTo(pos), 1.0E-9, name)
                assertEquals(0.0, shot.velocityAfter(after, WAY).distanceTo(shot.start(velocity)), 1.0E-9, name)
                assertEquals(0.0, shot.velocityFor(pos, after).distanceTo(WAY), 1.0E-9, name)
            }
        }
    }

    @Test
    fun `a pearl slows before it moves, but after it on 1_8`() {
        val slowed = Vec3(0.6 * 0.99, (0.4 - 0.03) * 0.99, -0.7 * 0.99)
        for ((mechanics, moved) in mapOf(Mechanics.MODERN to slowed, Mechanics.V1_8 to WAY)) {
            val offset = Shot.pearl(mechanics).offsetAfter(1.0, WAY)
            assertEquals(0.0, offset.distanceTo(moved), 1.0E-9, "$mechanics")
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `nonsense shot parameters are rejected`() {
        for (speed in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { Shot(speed = speed) }
        }
        for (gravity in listOf(-0.05, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { Shot(speed = 3.0, gravity = gravity) }
        }
        for (drag in listOf(0.0, -0.5, 1.01, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { Shot(speed = 3.0, drag = drag) }
        }
    }

    @Test
    fun `it leaves a bow as fast as the game has it`() {
        for (ticks in 0..30) {
            val power = BowItem.getPowerForTime(ticks)
            assertEquals(if (power < 0.1f) null else power * 3.0, Shot.bow(ticks)?.speed, "after $ticks")
        }
    }

    @Test
    fun `pearls, tridents and wind charges are as fast as the game has them`() {
        assertEquals(EnderpearlItem.PROJECTILE_SHOOT_POWER.toDouble(), Shot.pearl(Mechanics.MODERN).speed)
        assertEquals(TridentItem.PROJECTILE_SHOOT_POWER.toDouble(), Shot.trident()?.speed)
        assertEquals(WindChargeItem.PROJECTILE_SHOOT_POWER.toDouble(), Shot.windCharge()?.speed)
    }
}
