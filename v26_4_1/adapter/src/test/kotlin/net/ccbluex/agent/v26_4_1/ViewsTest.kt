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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.Level
import net.minecraft.world.attribute.EnvironmentAttributes
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The views of the game's objects live as long as the objects do.
 *
 * @agent claude-opus-5-6
 */
class ViewsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val memory = ManagementFactory.getMemoryMXBean()

    @Test
    fun `an unloaded level is freed`() = assertFreed {
        TestLevel(TestWorld.flat()).also { it.toAgent() }
    }

    @Test
    fun `a removed entity is freed`() = assertFreed {
        ArmorStand(TestLevel(TestWorld.flat()), 0.5, 1.0, 0.5).also { it.toAgent() }
    }

    @Test
    fun `a closed menu is freed`() = assertFreed {
        TestLevel(TestWorld.flat()).player(Vec3(0.5, 1.0, 0.5)).inventoryMenu.also { it.toAgent() }
    }

    @Test
    fun `a view in use stays the same instance`() {
        val level = TestLevel(TestWorld.flat())
        val view = level.toAgent()
        memory.gc()
        assertSame(view, level.toAgent())
    }

    @Test
    fun `respawn anchors work by the dimension type and not by the id of the level`() {
        val arena = TestLevel(TestWorld.flat(), BuiltinDimensionTypes.NETHER).toAgent()

        assertEquals(Level.OVERWORLD, arena.dimension())
        assertTrue(arena.respawnAnchorWorks(BlockPos.ZERO))
        assertFalse(TestLevel(TestWorld.flat()).toAgent().respawnAnchorWorks(BlockPos.ZERO))
    }

    @Test
    fun `respawn anchors work where the biome says so`() {
        val level = TestLevel(TestWorld.flat()) {
            addPositionalLayer(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS) { works, pos, _ -> works || pos.x > 8 }
        }.toAgent()

        assertFalse(level.respawnAnchorWorks(BlockPos.ZERO))
        assertTrue(level.respawnAnchorWorks(BlockPos(16, 0, 0)))
    }

    private fun assertFreed(create: () -> Any) {
        val dropped = WeakReference(create())
        assertTrue(
            (1..10).any {
                memory.gc()
                Thread.sleep(20)
                dropped.refersTo(null)
            },
        )
    }

}
