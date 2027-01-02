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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.WalkingBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
internal class HopelessStepTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `a walk ends when its only way keeps failing`() {
        val bedrock = Blocks.BEDROCK.defaultBlockState()
        val world = TestWorld().fill(-2, 0, -2, 12, 5, 2, bedrock)
            .fill(-1, 1, -1, 11, 4, 1, Blocks.AIR.defaultBlockState())
            .fill(5, 1, -1, 11, 1, 1, bedrock)
        val body = WalkingBody(world, TestWorld.feet(0, 1, 0))
        body.canMove = false
        assertEquals(Ending.UNREACHABLE, body.walkTo(Vec3.atBottomCenterOf(BlockPos(10, 2, 0)), 0.5))
    }
}
