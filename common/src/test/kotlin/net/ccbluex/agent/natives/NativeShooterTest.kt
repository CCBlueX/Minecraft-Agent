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
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.shoot.Clearance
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
class NativeShooterTest {

    private object Host : NativeActions {
        override fun requiredHitChance(distance: Double, overdrawnTicks: Int) = 0.3
    }

    private val arrow = Shot(speed = 3.0)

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
        private val blocks = level.toAgent().let {
            it.copyAtOnce()
            assertNotNull((it as NativeLevel).liveBlocks)
        }
        val shooter = NativeShooter(NativeSenses(blocks.registry), Host, aimHeight = null)
        private val stance get() = Stance(me.eyePosition, Vec3.ZERO, Vec3.ZERO)
        private var view = ViewRotation.ZERO

        fun tick(speed: Double, view: ViewRotation = ViewRotation(-90f, 0f)) {
            walker.setPos(walker.x, walker.y, walker.z + speed)
            walker.setDeltaMovement(0.0, 0.0, speed)
            shooter.senses.show(me, listOf(walker.toAgent()))
            (me as NativeMover).let {
                it.copyTo(shooter.body.player)
                it.nativeTraits().write(shooter.body.traits)
            }
            shooter.body.setView(view, view.yRot, 4.5)
            shooter.tick(assertNotNull(blocks.terrainAt(me.blockPosition())), lag = 0.0)
            this.view = view
        }

        fun aim(id: Int = target) =
            shooter.aimAt(id, arrow, stance, Clearance.CLEAR, delay = 1, mixture = null)

        fun isDue(overdrawnTicks: Int) =
            shooter.shouldShoot(target, arrow, stance, mixture = null, view, overdrawnTicks)
    }

    @Test
    fun `aims ahead of who walks`() {
        val range = Range()
        assertNull(range.aim())
        repeat(20) { range.tick(speed = 0.1) }

        val later = assertNotNull(range.shooter.positionInTicks(range.target, 5.0))
        assertTrue(abs(later.z) < 0.3 && abs(later.x - 15.5) < 1.0, "$later")
        val aim = assertNotNull(range.aim())
        assertTrue(aim.rotation.yRot in -93f..-90f, "${aim.rotation}")
        assertTrue(aim.hitChance in 0.05..1.0 && aim.flightTicks in 3.0..10.0, "${aim.hitChance} ${aim.flightTicks}")
    }

    @Test
    fun `shoots at who stands still`() {
        val range = Range()
        repeat(20) { range.tick(speed = 0.0) }
        assertFalse(range.isDue(overdrawnTicks = 0))

        val aim = assertNotNull(range.aim())
        range.tick(speed = 0.0, aim.rotation)
        assertTrue(range.isDue(overdrawnTicks = 40))
        assertNull(range.aim(range.target + 1000))
    }

    @Test
    fun `forgets whom it saw`() {
        val range = Range()
        repeat(5) { range.tick(speed = 0.0) }
        range.shooter.blockPlaced(BlockPos(3, 64, 0))
        range.shooter.clear()

        assertNull(range.shooter.positionInTicks(range.target, 5.0))
    }
}
