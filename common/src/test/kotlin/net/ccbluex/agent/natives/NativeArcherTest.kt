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
package net.ccbluex.agent.natives

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class NativeArcherTest {

    private val arrow = NativeShot(speed = 3.0, gravity = 0.05, drag = 0.99, slowsFirst = true)

    @BeforeTest
    fun load() {
        TestInventories.bootstrap()
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    private inner class Range {
        private val level = TestLevel(TestWorld().fill(-4, 63, -4, 24, 63, 4))
        private val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).toAgent()
        private val walker = level.playerNamed("Walker", Vec3(15.5, 64.0, -2.5))
        val target = walker.toAgent().id
        private val blocks = (level.toAgent().snapshot(0, 0, 0, 0, 0, 0) as NativeSnapshot).let {
            it.registry
            assertNotNull((level.toAgent() as NativeLevel).liveBlocks)
        }
        val archer = NativeArcher(NativeSenses(blocks.registry))

        fun tick(speed: Double, view: ViewRotation = ViewRotation(-90f, 0f)) {
            walker.setPos(walker.x, walker.y, walker.z + speed)
            walker.setDeltaMovement(0.0, 0.0, speed)
            archer.senses.show(me, listOf(walker.toAgent()))
            (me as NativeMover).let {
                it.copyTo(archer.body.player)
                it.nativeTraits().write(archer.body.traits)
            }
            archer.body.setView(view, view.yRot, 4.5)
            archer.tick(blocks.terrainAt(me.blockPosition()), lag = 0.0)
        }
    }

    @Test
    fun `aims ahead of who walks`() {
        val range = Range()
        assertNull(range.archer.aimAt(range.target, arrow, clearance = 1))
        repeat(20) { range.tick(speed = 0.1) }

        val later = assertNotNull(range.archer.positionInTicks(range.target, 5.0))
        assertTrue(abs(later.z) < 0.3 && abs(later.x - 15.5) < 1.0, "$later")
        val aim = assertNotNull(range.archer.aimAt(range.target, arrow, clearance = 1))
        assertTrue(aim.rotation.yRot in -93f..-90f, "${aim.rotation}")
        assertTrue(aim.hitChance in 0.05..1.0 && aim.flightTicks in 3.0..10.0, "${aim.hitChance} ${aim.flightTicks}")
    }

    @Test
    fun `shoots at who stands still`() {
        val range = Range()
        repeat(20) { range.tick(speed = 0.0) }
        assertFalse(range.archer.shouldShoot(range.target, arrow, overdrawnTicks = 0))

        val aim = assertNotNull(range.archer.aimAt(range.target, arrow, clearance = 1))
        range.tick(speed = 0.0, aim.rotation)
        assertTrue(range.archer.shouldShoot(range.target, arrow, overdrawnTicks = 40))
        assertNull(range.archer.aimAt(range.target + 1000, arrow, clearance = 1))
    }

    @Test
    fun `forgets whom it saw`() {
        val range = Range()
        repeat(5) { range.tick(speed = 0.0) }
        range.archer.blockPlaced(BlockPos(3, 64, 0))
        range.archer.clear()

        assertNull(range.archer.positionInTicks(range.target, 5.0))
    }
}
