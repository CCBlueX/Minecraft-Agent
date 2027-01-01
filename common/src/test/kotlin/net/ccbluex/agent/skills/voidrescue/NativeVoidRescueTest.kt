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
package net.ccbluex.agent.skills.voidrescue

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativeSnapshot
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class NativeVoidRescueTest {

    @BeforeTest
    fun load() {
        TestInventories.bootstrap()
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    /**
     * A player on an island from -6 to 6, looking along x.
     */
    private inner class Island {
        private val level = TestLevel(TestWorld().fill(-6, 63, -6, 6, 63, 6))
        private val me = level.playerNamed("Me", Vec3(4.5, 64.0, 0.5)).apply { yRot = -90f }
        private val backing = TestBody(me)
        val body = FakeAgentBody(backing)
        val kotlin = VoidSafety()
        val rescue = NativeVoidRescue(kotlin)
        val agent: Agent = testAgent(body, Skills(voidRescue = rescue))
        val pressed get() = backing.pressed
        val looked get() = backing.looked

        init {
            (level.toAgent().snapshot(0, 0, 0, 0, 0, 0) as NativeSnapshot).registry
            me.inventory.setItem(3, ItemStack(Items.STONE, 64))
        }

        fun tick(x: Double, y: Double, motion: Double, onGround: Boolean) {
            me.setPos(x, y, 0.5)
            me.setDeltaMovement(motion, 0.0, 0.0)
            me.setOnGround(onGround)
            agent.tick()
        }
    }

    @Test
    fun `the library catches a fall with a block`() {
        val island = Island()
        island.tick(4.5, 64.0, 0.0, onGround = true)
        assertFalse(island.rescue.isRescuing)
        island.tick(8.0, 64.2, 0.4, onGround = false)

        assertTrue(island.rescue.isRescuing)
        assertFalse(island.kotlin.isRescuing)
        assertEquals(3, island.body.selectedHotbar)
        assertTrue(assertNotNull(island.looked).xRot > 30f, "${island.looked}")
        assertTrue(island.pressed.backward, "${island.pressed}")

        island.tick(6.0, 64.0, 0.0, onGround = true)
        assertFalse(island.rescue.isRescuing)
        assertEquals(-1, island.body.selectedHotbar)
    }

    @Test
    fun `the library holds the keys at the edge`() {
        val island = Island()
        val forward = Input(true, false, false, false, false, false, true)
        island.tick(4.5, 64.0, 0.0, onGround = true)
        assertEquals(forward, island.rescue.guard(island.agent, forward))

        island.tick(7.1, 64.0, 0.15, onGround = true)
        val held = island.rescue.guard(island.agent, forward)
        assertTrue(held != forward || island.body.safeWalk, "$held")
    }

    @Test
    fun `a fall Kotlin began stays with Kotlin`() {
        val island = Island()
        island.tick(8.0, 64.2, 0.4, onGround = false)
        island.tick(8.3, 64.0, 0.4, onGround = false)

        assertTrue(island.kotlin.isRescuing)
    }

    @Test
    fun `lets go of a fall`() {
        val island = Island()
        island.tick(4.5, 64.0, 0.0, onGround = true)
        island.tick(8.0, 64.2, 0.4, onGround = false)
        island.rescue.letGo(island.agent)

        assertFalse(island.rescue.isRescuing)
        assertEquals(-1, island.body.selectedHotbar)
    }
}
