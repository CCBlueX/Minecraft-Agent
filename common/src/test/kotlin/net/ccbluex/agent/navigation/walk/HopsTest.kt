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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.entity.ai.attributes.Attributes
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * When a sprinting player jumps along.
 *
 * @agent claude-opus-5-6
 */
class HopsTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    /**
     * Whether a player whose jump has [strength] hops to an aim [distance] blocks ahead in [world].
     */
    private fun hops(strength: Double, distance: Double, world: TestWorld = TestWorld.flat()): Boolean {
        val start = Vec3(0.5, 1.0, 0.5)
        val player = TestLevel(world).player(start, 0f)
        player.setOnGround(true)
        player.isSprinting = true
        checkNotNull(player.getAttribute(Attributes.JUMP_STRENGTH)).baseValue = strength
        return Hops(TestBody(player).context(), Stride()).starts(start, start.add(0.0, 0.0, distance))
    }

    @Test
    fun `a higher jump needs more room`() {
        assertEquals(listOf(false, true), listOf(3.9, 4.0).map { hops(0.42, it) })
        assertEquals(listOf(false, true), listOf(4.0, 8.0).map { hops(0.7, it) })
        val ceiling = TestWorld.flat().fill(-3, 5, -3, 3, 5, 12)
        assertEquals(listOf(true, false), listOf(0.42, 0.7).map { hops(it, distance = 8.0, ceiling) })
    }
}
