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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.skills.withOldMechanics
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * An [AimControl] at (0, 1, 0) that watches a player and shoots at it with a drawn bow, the arrows flown by
 * [SimulatedArrow].
 */
open class AimControlTest {

    /**
     * Whether the native library aims.
     */
    protected open val isNative = false

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val SPRINT = Vec3(0.2806, 0.0, 0.0)
        private const val DRAWN = 20
    }

    /**
     * [handle] in a level with 1.8 rules.
     */
    private class OldBody(handle: AgentBody) : AgentBody by handle {
        override val player = handle.player.withOldMechanics()
        override val level = player.level()
    }

    /**
     * [handle] in a level that counts how often it is asked for a block or a way.
     *
     * @agent claude-opus-5-6
     */
    private class CountingBody(handle: AgentBody) : AgentBody by handle {
        var looks = 0
        override val level = object : Level by handle.level {
            override fun getBlockState(pos: BlockPos) = handle.level.getBlockState(pos).also { looks++ }
            override fun clip(context: ClipContext) = handle.level.clip(context).also { looks++ }
            override fun noBlockCollision(entity: Entity?, box: AABB) =
                handle.level.noBlockCollision(entity, box).also { looks++ }
        }
    }

    private inner class Range(
        world: TestWorld = TestWorld.flat(),
        feet: Vec3 = TestWorld.feet(-10, 1, 22),
        private val mechanics: Mechanics = Mechanics.MODERN,
        options: AimOptions = AimOptions.DEFAULT,
    ) {
        private val level = TestLevel(world)
        private val shooter = level.player(TestWorld.feet(0, 1, 0))
        val runner = level.player(feet, yRot = -90f).apply { isSprinting = true }
        val handle = TestAgentBody(shooter)
        val body = when {
            mechanics == Mechanics.V1_8 -> OldBody(handle)
            isNative -> handle.also { it.level.copyAtOnce() }
            else -> KotlinBody(handle)
        }
        val aimControl = AimControl(body, options)
        val target = runner.toAgent()

        /**
         * What the shooter moves a tick.
         */
        var drift = Vec3.ZERO

        private fun move(step: Vec3) {
            val pos = target.position().add(step)
            runner.setPos(pos.x, pos.y, pos.z)
            shooter.setOldPosAndRot()
            shooter.setDeltaMovement(drift.x, drift.y, drift.z)
            shooter.setPos(shooter.position().add(McVec3(drift.x, drift.y, drift.z)))
        }

        fun watch(ticks: Int, step: Vec3 = SPRINT) = repeat(ticks) {
            move(step)
            aimControl.tick(listOf(body.player, target))
        }

        fun look(rotation: ViewRotation) {
            shooter.yRot = rotation.yRot
            shooter.xRot = rotation.xRot
        }

        fun aim(clearance: Clearance = Clearance.WIDE, mixture: Mixture? = null) =
            aimControl.aimAt(target, DRAWN, clearance, mixture = mixture)

        /**
         * Aims for some ticks as a player does: the server knows each view a tick later.
         */
        fun aimFor(ticks: Int, step: Vec3 = SPRINT) = repeat(ticks) {
            val aim = assertNotNull(aim())
            watch(ticks = 1, step)
            look(aim.rotation)
        }

        /**
         * Where the target is expected ten ticks from now.
         */
        fun expected(): Vec3 = assertNotNull(aimControl.positionInTicks(target, 10.0))

        /**
         * The view that hits the target when it stops now.
         */
        fun viewOfTarget(): ViewRotation {
            val flight = launch(eye = body.player.eyePosition).flightTo(target.position().add(0.0, 0.9, 0.0))
            return assertNotNull(flight).rotation
        }

        /**
         * Whether an arrow along [rotation] that leaves next tick hits the target, who goes on by [step] a tick. It
         * leaves as the game has it: 26.4.1 adds the movement of the shooter, 1.8 starts 0.16 to its right.
         */
        fun hits(rotation: ViewRotation, step: Vec3 = SPRINT): Boolean {
            move(step)
            val direction = Vec3.directionFromRotation(rotation.xRot, rotation.yRot)
            val right = Vec3.directionFromRotation(0f, rotation.yRot + 90f)
            val eye = body.player.eyePosition.subtract(0.0, 0.1, 0.0)
            val arrow = if (mechanics == Mechanics.V1_8) {
                SimulatedArrow(target.level(), eye.add(right.scale(0.16)), direction.scale(3.0), false)
            } else {
                SimulatedArrow(target.level(), eye, direction.scale(3.0).add(drift), false)
            }
            return (1..40).any {
                move(step)
                val pos = arrow.pos
                arrow.tick()
                target.boundingBox.clip(pos, arrow.pos) != null
            }
        }
    }

    @Test
    fun `an arrow meets a runner who is somewhere else by then`() {
        val range = Range()
        range.watch(ticks = 40)
        val aim = assertNotNull(range.aim())
        assertTrue(aim.hitChance in 0.4..1.0, "hits with ${aim.hitChance}")
        assertTrue(range.hits(aim.rotation))
    }

    @Test
    fun `an arrow at where a runner is now misses`() {
        val range = Range()
        range.watch(ticks = 40)
        assertFalse(range.hits(range.viewOfTarget()))
    }

    @Test
    fun `who swims or sleeps is aimed at as low as it lies`() {
        for ((pose, step) in listOf(Pose.SWIMMING to SPRINT.scale(0.3), Pose.SLEEPING to Vec3.ZERO)) {
            val range = Range()
            range.runner.pose = pose
            range.runner.refreshDimensions()
            range.watch(ticks = 40, step = step)
            assertTrue(range.hits(assertNotNull(range.aim()).rotation, step), "$pose")
        }
    }

    @Test
    fun `an arrow keeps the movement of who shoots it, but not on old versions`() {
        val aims = Mechanics.entries.associateWith { mechanics ->
            val range = Range(feet = TestWorld.feet(0, 1, 30), mechanics = mechanics)
            range.drift = Vec3(0.28, 0.0, 0.0)
            range.watch(ticks = 20, step = Vec3.ZERO)
            val aim = assertNotNull(range.aim(), "$mechanics").rotation
            val ahead = range.body.eyePositionInTicks(1)
            val straight = ViewRotation.fromVector(range.target.position().subtract(ahead)).yRot
            assertTrue(range.hits(aim, step = Vec3.ZERO), "$mechanics")
            aim.yRot - straight
        }
        assertTrue(aims.getValue(Mechanics.MODERN) > 4f, "aims against its own movement, $aims")
        assertTrue(aims.getValue(Mechanics.V1_8) in -0.5f..0f, "aims from its right hand, $aims")
    }

    @Test
    fun `a slow connection makes it aim further ahead`() {
        val range = Range()
        range.watch(ticks = 40)
        val soon = assertNotNull(range.aimControl.positionInTicks(range.target, 5.0))
        range.handle.latencyMillis = 200
        val late = assertNotNull(range.aimControl.positionInTicks(range.target, 5.0))
        assertEquals(4 * SPRINT.x, late.x - soon.x, 0.2)
    }

    @Test
    fun `a packet that comes late is no step back`() {
        val range = Range()
        range.watch(ticks = 40)
        val before = assertNotNull(range.aimControl.positionInTicks(range.target, 6.0))
        range.watch(ticks = 1, step = Vec3.ZERO)
        val after = assertNotNull(range.aimControl.positionInTicks(range.target, 5.0))
        assertEquals(before.x, after.x, 0.1)
    }

    @Test
    fun `asking for an aim that there is not changes nothing`() {
        val (asked, quiet) = List(2) { Range() }
        for (range in listOf(asked, quiet)) {
            repeat(30) {
                range.watch(ticks = 1, step = if (it % 9 < 5) SPRINT else SPRINT.reverse())
                if (range === asked) assertNull(range.aimControl.aimAt(range.target, drawTicks = 5, Clearance.ANY))
            }
        }
        assertEquals(quiet.expected(), asked.expected())
    }

    @Test
    fun `nothing is known about who was not seen moving`() {
        val range = Range()
        range.watch(ticks = 1)
        assertTrue(range.aimControl.canPredict(range.target))
        assertNull(range.aimControl.positionInTicks(range.target, 5.0))
        assertNull(range.aim())
        assertFalse(range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 20))
    }

    @Test
    fun `what was seen is forgotten when cleared`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNotNull(range.aimControl.positionInTicks(range.target, 5.0))
        range.aimControl.clear()
        assertNull(range.aimControl.positionInTicks(range.target, 5.0))
    }

    @Test
    fun `nothing is let go by what was expected before a break`() {
        for (isBreak in listOf(false, true)) {
            val range = Range()
            range.watch(ticks = 40)
            assertNotNull(range.aim())
            if (isBreak) range.aimControl.clear()
            range.watch(ticks = 2)
            range.look(assertNotNull(range.aimControl.aimAt(range.target, DRAWN, delay = 0)).rotation)
            assertEquals(!isBreak, range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
        }
    }

    @Test
    fun `a bow hardly drawn does not reach`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNull(range.aimControl.aimAt(range.target, drawTicks = 5, Clearance.ANY))
        assertNull(range.aimControl.aimAt(range.target, drawTicks = 1, Clearance.ANY))
    }

    @Test
    fun `a wall leaves only a shot through it`() {
        val range = Range(TestWorld.flat().fill(-20, 1, 10, 20, 12, 10))
        range.watch(ticks = 10)
        assertNull(range.aim(Clearance.WIDE))
        assertNull(range.aim(Clearance.CLEAR))
        assertNotNull(range.aim(Clearance.ANY))
    }

    @Test
    fun `nothing is expected of who does not walk`() {
        val gliding = Range()
        gliding.watch(ticks = 20)
        gliding.runner.startFallFlying()
        assertFalse(gliding.aimControl.canPredict(gliding.target))
        assertNull(gliding.aimControl.positionInTicks(gliding.target, 5.0))
        assertNull(gliding.aim())

        val riding = object : Player by gliding.target {
            override val isFallFlying = false
            override val isPassenger = true
        }
        assertFalse(gliding.aimControl.canPredict(riding))

        val hovering = Range()
        hovering.runner.setOnGround(false)
        hovering.watch(ticks = 20)
        assertFalse(hovering.aimControl.canPredict(hovering.target))
        assertNull(hovering.aimControl.positionInTicks(hovering.target, 5.0))
        assertNull(hovering.aim())
    }

    @Test
    fun `the bow is let go once the view on the server hits`() {
        val range = Range()
        range.watch(ticks = 40)
        assertFalse(range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0), "nobody aimed yet")
        range.aimFor(ticks = 4)
        assertTrue(range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
        range.look(range.viewOfTarget())
        assertFalse(range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
    }

    @Test
    fun `the bow is not let go before it is drawn as long as wanted`() {
        for ((distance, missingTicks) in listOf(6 to 17, 12 to 10)) {
            val range = Range(feet = TestWorld.feet(0, 1, distance))
            range.watch(ticks = 40, step = Vec3.ZERO)
            range.aimFor(ticks = 4, step = Vec3.ZERO)
            for (overdrawnTicks in listOf(-missingTicks, -1, 0)) {
                val isLetGo = range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks)
                assertEquals(overdrawnTicks == 0, isLetGo, "$distance blocks away, $overdrawnTicks ticks")
            }
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `the host says how likely a hit has to be`() {
        for (isStrict in listOf(false, true)) {
            val options = AimOptions.DEFAULT.withRequiredHitChance { _, _ -> if (isStrict) 1.0 else 0.1 }
            val range = Range(options = options)
            range.watch(ticks = 40)
            range.aimFor(ticks = 4)
            assertEquals(!isStrict, range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `what flies slower is aimed higher and further ahead`() {
        val range = Range()
        range.watch(ticks = 40)
        val aims = listOf(Shot.CROSSBOW, assertNotNull(Shot.trident()), Shot.pearl(Mechanics.MODERN)).map {
            assertNotNull(range.aimControl.aimAt(range.target, it, Clearance.ANY))
        }
        assertEquals(aims.sortedBy { it.flightTicks }, aims)
        assertEquals(aims.sortedByDescending { it.rotation.xRot }, aims)
        val drawn = range.aimControl.aimAt(range.target, Shot(speed = 3.0), Clearance.WIDE)
        assertEquals(range.aim()?.rotation, drawn?.rotation)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `an aim looks at less than a thousand blocks`() {
        val range = Range()
        val body = CountingBody(range.body)
        val aimControl = AimControl(body)
        repeat(40) {
            range.watch(ticks = 1)
            aimControl.tick(listOf(body.player, range.target))
        }
        assertNotNull(aimControl.aimAt(range.target, DRAWN))
        assertTrue(body.looks in 1..<1_000, "${body.looks}")
    }

    @Test
    fun `a mixture is weighed against what it saw`() {
        val range = Range()
        range.watch(ticks = 40)
        val own = assertNotNull(range.aim()).rotation.yRot
        val turning = Ways(range.target.position(), Way(1.0, SPRINT.reverse()))
        val both = assertNotNull(range.aim(mixture = turning)).rotation.yRot
        val here = range.viewOfTarget().yRot
        assertTrue(own < here, "leads to the left, $own of $here")
        assertTrue(both > own + 1f, "expects it to turn, $both instead of $own")
    }

    @Test
    fun `an arrow meets who goes as its mixture says, seen moving before or not`() {
        for (ticks in listOf(1, 40)) {
            val range = Range()
            range.watch(ticks)
            val pos = range.target.position()
            val aim = assertNotNull(range.aim(mixture = Ways(pos, Way(1.0, SPRINT))))
            val flight = Flight(aim.rotation, aim.flightTicks)
            val arrival = launch(eye = range.body.eyePositionInTicks(1)).arrivalOf(flight)
            assertEquals(pos.x + SPRINT.x * (1.5 + aim.flightTicks), arrival.x, 0.1)
            assertTrue(range.hits(aim.rotation))
        }
    }

    @Test
    fun `up close a sure mixture needs no aim before the shot`() {
        for ((distance, isClose) in listOf(10 to true, 22 to false)) {
            val range = Range(feet = TestWorld.feet(0, 1, distance))
            range.watch(ticks = 40, step = Vec3.ZERO)
            val staying = Ways(range.target.position(), Way(1.0, Vec3.ZERO))
            val aim = assertNotNull(range.aimControl.aimAt(range.target, DRAWN, delay = 0, mixture = staying))
            range.look(aim.rotation)
            assertEquals(isClose, range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0, staying))
            assertFalse(range.aimControl.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
        }
    }

    @Test
    fun `a mixture that keeps being wrong counts less`() {
        val range = Range(feet = TestWorld.feet(-20, 1, 22))
        range.watch(ticks = 40)
        val asides = List(20) {
            range.watch(ticks = 1)
            val turning = Ways(range.target.position(), Way(1.0, SPRINT.reverse(), deviation = 0.6))
            val both = assertNotNull(range.aim(Clearance.ANY, turning)).rotation.yRot
            both - assertNotNull(range.aim(Clearance.ANY)).rotation.yRot
        }
        assertTrue(asides.first() > 10f, "$asides")
        assertEquals(0f, asides.last(), 1f, "$asides")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a mixture without modes or weight counts as no prediction`() {
        val unseen = Range()
        unseen.watch(ticks = 1)
        val pos = unseen.target.position()
        val empty = Ways(pos)
        val zero = Ways(pos, Way(0.0, SPRINT))
        for (bad in listOf(empty, zero)) {
            assertNull(unseen.aim(Clearance.ANY, bad))
            assertFalse(unseen.aimControl.shouldShoot(unseen.target, DRAWN, overdrawnTicks = 20, bad))
        }

        val seen = Range(feet = TestWorld.feet(0, 1, 10))
        seen.watch(ticks = 40, step = Vec3.ZERO)
        val seenPos = seen.target.position()
        val own = assertNotNull(seen.aim(Clearance.ANY))
        for (bad in listOf(Ways(seenPos), Ways(seenPos, Way(0.0, Vec3.ZERO)))) {
            assertEquals(own.rotation, assertNotNull(seen.aim(Clearance.ANY, bad)).rotation)
            seen.look(own.rotation)
            assertFalse(seen.aimControl.shouldShoot(seen.target, DRAWN, overdrawnTicks = 0, bad))
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `nothing is let go where no wide shot is found`() {
        val wall = TestWorld.flat().fill(-5, 1, 7, 5, 1, 7)
            .fill(-5, 2, 7, 5, 2, 7, Blocks.STONE_SLAB.defaultBlockState())
        var hidden = 0
        for (distance in 32..100) {
            val behind = Range(world = wall, feet = Vec3(0.5, 1.0, distance / 4.0))
            behind.watch(ticks = 5, step = Vec3.ZERO)
            if (behind.aim(Clearance.WIDE) != null) continue
            val aim = behind.aim(Clearance.ANY) ?: continue
            hidden++
            for (up in 0..40) {
                behind.look(ViewRotation(aim.rotation.yRot, aim.rotation.xRot - up / 20f))
                behind.watch(ticks = 1, step = Vec3.ZERO)
                val isLetGo = behind.aimControl.shouldShoot(behind.target, DRAWN, overdrawnTicks = 20)
                assertFalse(isLetGo, "$distance quarters away, $up twentieths of a degree up")
            }
        }
        assertTrue(hidden > 0)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a free shot past cover is aimed at and let go`() {
        val corner = TestWorld.flat().fill(-5, 1, 7, -1, 4, 7)
        for (clearance in listOf(Clearance.ANY, Clearance.CLEAR, Clearance.WIDE)) {
            val peeking = Range(world = corner, feet = Vec3(0.01, 1.0, 8.5))
            peeking.watch(ticks = 5, step = Vec3.ZERO)
            assertNotNull(peeking.aim(Clearance.WIDE), "a wide shot exists")
            repeat(4) {
                val aim = assertNotNull(peeking.aim(clearance), "corner $clearance")
                peeking.watch(ticks = 1, step = Vec3.ZERO)
                peeking.look(aim.rotation)
            }
            assertTrue(
                peeking.aimControl.shouldShoot(peeking.target, DRAWN, overdrawnTicks = 20),
                "should shoot past corner with $clearance",
            )
        }

        val lowWall = TestWorld.flat().fill(-5, 1, 7, 5, 1, 7)
            .fill(-5, 2, 7, 5, 2, 7, Blocks.STONE_SLAB.defaultBlockState())
        for (clearance in listOf(Clearance.ANY, Clearance.CLEAR, Clearance.WIDE)) {
            val behindLow = Range(world = lowWall, feet = TestWorld.feet(0, 1, 14))
            behindLow.watch(ticks = 5, step = Vec3.ZERO)
            val mixture = Ways(behindLow.target.position(), Way(1.0, Vec3.ZERO, deviation = 0.6))
            assertNotNull(behindLow.aim(Clearance.WIDE, mixture), "a wide shot exists over low cover")
            repeat(4) {
                val aim = assertNotNull(behindLow.aim(clearance, mixture), "low cover $clearance")
                behindLow.watch(ticks = 1, step = Vec3.ZERO)
                behindLow.look(aim.rotation)
            }
            assertTrue(
                behindLow.aimControl.shouldShoot(behindLow.target, DRAWN, overdrawnTicks = 20, mixture),
                "should shoot over low cover with $clearance",
            )
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `stale ticks of a host mixture bound the lead and mark rest`() {
        val unseen = Range()
        val pos = unseen.target.position()
        val fresh = assertNotNull(unseen.aim(Clearance.ANY, Ways(pos, Way(1.0, SPRINT), staleTicks = 0)))
        val brief = assertNotNull(unseen.aim(Clearance.ANY, Ways(pos, Way(1.0, SPRINT), staleTicks = 3)))
        val longStale = assertNotNull(unseen.aim(Clearance.ANY, Ways(pos, Way(1.0, SPRINT), staleTicks = 40)))
        assertEquals(brief.rotation.yRot, longStale.rotation.yRot, 1e-4f)
        assertTrue(abs(longStale.rotation.yRot - fresh.rotation.yRot) < 2f, "$fresh vs $longStale")

        for (seenTicks in listOf(0, 1)) {
            val resting = Range(feet = TestWorld.feet(0, 1, 16))
            resting.watch(ticks = seenTicks, step = Vec3.ZERO)
            val restPos = resting.target.position()
            val moving = Ways(restPos, Way(0.5, SPRINT), Way(0.5, Vec3.ZERO), age = 8, staleTicks = 1)
            val atRest = Ways(restPos, Way(0.5, SPRINT), Way(0.5, Vec3.ZERO), age = 8, staleTicks = 5)
            val movingYaw = abs(assertNotNull(resting.aim(Clearance.ANY, moving)).rotation.yRot)
            val restYaw = abs(assertNotNull(resting.aim(Clearance.ANY, atRest)).rotation.yRot)
            assertTrue(restYaw < 1.5f && movingYaw - restYaw > 3f, "seen=$seenTicks moving=$movingYaw rest=$restYaw")
        }
    }
}
