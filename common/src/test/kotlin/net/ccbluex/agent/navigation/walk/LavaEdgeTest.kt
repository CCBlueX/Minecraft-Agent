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
import net.ccbluex.agent.navigation.WalkingBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal class LavaEdgeTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `a jump beside a pool takes off before the lava`() {
        val stone = Blocks.STONE.defaultBlockState()
        for (dx in 0..9 step 3) {
            for (dz in 0..9 step 3) {
                val world = TestWorld().fill(-8, -2, -8, 12, 0, 12, stone)
                    .fill(4, 0, 3, 7, 0, 6, Blocks.LAVA.defaultBlockState())
                    .set(2, 1, 2, stone).set(2, 1, 3, stone).set(3, 1, 3, stone)
                    .set(2, 2, 2, stone).set(2, 2, 3, stone).set(2, 3, 2, stone).set(3, 3, 2, stone)
                val body = WalkingBody(world, Vec3(4.05 + dx / 10.0, 1.0, 1.05 + dz / 10.0))
                body.walkTo(Vec3.atBottomCenterOf(BlockPos(3, 2, 3)), 0.6, ticks = 120) {
                    assertTrue(body.handle.y >= 1.0, "stepped into the lava from $dx $dz at ${body.handle.position()}")
                }
            }
        }
    }

    @Test
    fun `a walk keeps clear of falling lava beside it`() {
        for (offset in 0..8) {
            val world = TestWorld().fill(-4, 0, -4, 4, 0, 12, Blocks.STONE.defaultBlockState())
                .fill(1, 1, 3, 1, 3, 3, Blocks.LAVA.defaultBlockState())
                .fill(-1, 1, 1, -1, 3, 8, Blocks.STONE.defaultBlockState())
            val body = WalkingBody(world, Vec3(0.3 + offset / 10.0, 1.0, 0.5))
            body.walkTo(Vec3.atBottomCenterOf(BlockPos(0, 1, 8)), 0.6, ticks = 120) {
                val player = body.handle
                val touches = player.x + 0.3 > 1.0 && player.z + 0.3 > 3.0 && player.z - 0.3 < 4.0
                assertFalse(touches, "touched the lava from $offset at ${player.position()}")
            }
        }
    }
}
