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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.DestinationSource
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attributes
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A client player that runs from [start] to [goal] through [world] with one navigator, as often as asked, moved and
 * turned as the game does it. Its route search reads [blocks]; a route comes up to [lateTicks] late.
 *
 * @agent claude-opus-5-6
 */
internal class ParkourRun(
    world: TestWorld,
    blocks: LevelBlocks,
    private val start: Vec3,
    private val goal: Vec3,
    private val random: Random,
    private val lateTicks: Int = 0,
    speed: Double = 0.1,
    private val yRot: Float = 0f,
) {
    private val handle = TestLevel(world).player(start, yRot)
        .also { checkNotNull(it.getAttribute(Attributes.MOVEMENT_SPEED)).baseValue = speed }
    private val body = ClientLike(TestBody(handle), blocks)
    private val state = PlayerMotion(Terrain.live(body.level), MotionTraits.capture(body.player))
        .also { it.reset(body.player) }

    /**
     * Every tick of the last run, for the message of a failed test.
     */
    val trace = ArrayList<String>()
    private var isWalking = false
    private val navigator = Navigator(body, Options(canBreak = false, canPlace = false, riskyJumps = true))

    /**
     * The sprinting the server sends back, and the tick it arrives at.
     */
    private val echoes = ArrayList<Pair<Int, Boolean>>()

    init {
        navigator.follow(object : DestinationSource {
            override fun goal() = goal.takeIf { isWalking }
            override fun radius() = RADIUS
        })
    }

    /**
     * Runs from the start; the ticks the way took, or null when the player fell below [lowest] or never came.
     */
    fun play(lowest: Double): Int? {
        restart()
        var late = random.nextInt(lateTicks + 1)
        for (tick in 0 until TIMEOUT) {
            if (state.y < lowest) return null
            if (state.position.horizontalDistanceTo(goal) <= RADIUS + 0.1 && abs(state.y - goal.y) < 1.0) {
                repeat(random.nextInt(ARRIVED_TICKS)) { tick() }
                return tick
            }
            if (late-- <= 0) {
                ForkJoinPool.commonPool().awaitQuiescence(SEARCH_SECONDS, TimeUnit.SECONDS)
                late = random.nextInt(lateTicks + 1)
            }
            tick()
        }
        return null
    }

    /**
     * Puts the player back to the start as the server does and lets it stand a while.
     */
    private fun restart() {
        isWalking = false
        trace.clear()
        handle.yRot = yRot
        handle.xRot = 0f
        handle.setShiftKeyDown(false)
        handle.pose = Pose.STANDING
        state.reset(start, PlayerMotion.RESTING, onGround = true)
        setSprinting(false)
        place(Vec3.ZERO)
        repeat(STANDING_TICKS) { tick() }
        isWalking = true
    }

    private fun setSprinting(isSprinting: Boolean) {
        state.isSprinting = isSprinting
        handle.isSprinting = isSprinting
    }

    private fun tick() {
        handle.tickCount++
        echoes.removeAll { (at, isSprinting) ->
            (at <= handle.tickCount).also { if (it) setSprinting(isSprinting) }
        }
        val wasSprinting = state.isSprinting
        navigator.tick()
        val (keys, yRot) = body.apply()
        val last = state.position
        state.tick(yRot, keys.forwardImpulse.toInt(), keys.strafeImpulse.toInt(), keys.jump, keys.sprint, keys.shift)
        handle.isSprinting = state.isSprinting
        if (state.isSprinting != wasSprinting) {
            echoes += handle.tickCount + 1 + random.nextInt(ECHO_TICKS) to state.isSprinting
        }
        handle.setShiftKeyDown(state.sneaking)
        handle.pose = if (state.crouching) Pose.CROUCHING else Pose.STANDING
        place(state.position.subtract(last))
        trace += "${state.position} moving ${state.deltaX} ${state.deltaZ} yaw $yRot ground ${state.onGround} $keys"
    }

    private fun place(moved: Vec3) {
        handle.setPos(state.x, state.y, state.z)
        handle.deltaMovement = Vec3(state.deltaX, state.deltaY, state.deltaZ).toMinecraft()
        handle.setOnGroundWithMovement(state.onGround, moved.toMinecraft())
        handle.horizontalCollision = state.horizontalCollision
    }

    /**
     * [base] turning and pressing as a client body does.
     */
    private class ClientLike(private val base: TestBody, private val blocks: LevelBlocks) : Body by base {
        private val turning = Turning.humanPaced(Turning.eased())
        private var next: ViewRotation? = null
        private var pressed = Input.EMPTY

        override val level: Level = object : Level by base.level {
            override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = blocks
        }
        override val traits = BodyTraits(jumpClimbsLadders = true, exactSimulation = true)
        override val movementYRot: Float get() = next?.yRot ?: player.yRot
        override val inputYRot: Float get() = player.yRot
        override val isViewTakenOver: Boolean get() = true

        override fun press(input: Input, exact: Boolean) {
            pressed = input
        }

        override fun look(rotation: ViewRotation, purpose: LookPurpose) {
            if (purpose == LookPurpose.VIEW) return
            val from = ViewRotation(player.yRot, player.xRot)
            val turned = turning.turn(from, rotation, purpose)
            next = ViewRotation(
                from.yRot + ((turned.yRot - from.yRot) / MOUSE_STEP).roundToInt() * MOUSE_STEP,
                (from.xRot + ((turned.xRot - from.xRot) / MOUSE_STEP).roundToInt() * MOUSE_STEP).coerceIn(-90f, 90f),
            )
        }

        fun apply(): Pair<Input, Float> {
            val frame = player.yRot
            next?.let {
                base.handle.yRot = it.yRot
                base.handle.xRot = it.xRot
            }
            next = null
            return (pressed.turned(frame, player.yRot) to player.yRot).also { pressed = Input.EMPTY }
        }
    }

    private companion object {
        const val RADIUS = 0.5
        const val TIMEOUT = 200
        const val ARRIVED_TICKS = 20
        const val SEARCH_SECONDS = 5L
        const val MOUSE_STEP = 0.15f
        const val ECHO_TICKS = 3
        const val STANDING_TICKS = 24
    }
}
