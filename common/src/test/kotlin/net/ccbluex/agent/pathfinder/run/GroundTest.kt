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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.TrapDoorBlock
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal class GroundTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val room = TestWorld().fill(0, 0, 0, 1, 0, 0)

    @Test
    fun `a floor catches a fall as deep as allowed`() {
        val ground = Ground(room.terrain(), maxFall = 3)
        assertTrue(ground.isBelow(0.5, 4.5, 0.5))
        assertFalse(ground.isBelow(0.5, 5.5, 0.5))
    }

    @Test
    fun `a floor under magma or lava catches no fall`() {
        room.set(0, 3, 0, Blocks.MAGMA_BLOCK.defaultBlockState()).set(1, 3, 0, Blocks.LAVA.defaultBlockState())
        val ground = Ground(room.terrain(), maxFall = 3)
        assertFalse(ground.isBelow(0.5, 4.5, 0.5))
        assertFalse(ground.isBelow(1.5, 4.5, 0.5))
    }

    @Test
    fun `deep water catches a fall`() {
        room.fill(0, -9, 0, 0, 0, 0, Blocks.WATER.defaultBlockState())
        assertTrue(Ground(room.terrain(), maxFall = 3).isBelow(0.5, 3.5, 0.5))
    }

    @Test
    fun `an open trapdoor in a shaft catches no fall`() {
        val open = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true)
        val shaft = TestWorld().set(0, 3, 0, open)
        assertFalse(Ground(shaft.terrain(), maxFall = 3).isBelow(0.5, 4.5, 0.5))
    }

    @Test
    fun `an open trapdoor beside the feet is no floor`() {
        val open = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true)
        assertFalse(Ground(TestWorld().set(0, 3, 0, open).terrain(), maxFall = 3).isBelow(0.5, 3.5, 0.5))
    }

    @Test
    fun `a fall past an open trapdoor or into a ladder is caught`() {
        room.set(0, 3, 0, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true))
            .fill(1, 1, 0, 1, 2, 0, Blocks.LADDER.defaultBlockState())
        val ground = Ground(room.terrain(), maxFall = 3)
        assertTrue(ground.isBelow(0.5, 4.5, 0.5))
        assertTrue(ground.isBelow(1.5, 4.5, 0.5))
    }
}
