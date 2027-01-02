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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.navigation.landingPosition
import net.ccbluex.agent.navigation.nextEyePosition
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.Input
import kotlin.math.abs

/**
 * Telly bridging along a straight level [Bridge]: sprinting forwards on the floor placed so far, a jump from its end,
 * a quick turn round in the air to place the floor under and behind the flight, and forwards again once the predicted
 * sprinting landing lies squarely on placed blocks. Lateral steering keeps the player centered on the 1-wide strip,
 * and unaligned edges or late drops brake cleanly instead of overshooting into the void.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Telly(
    private val context: NavigationContext,
    private val actions: BlockActions,
    private val check: StepCheck,
) {

    private class Geometry(
        val bridge: Bridge,
        val way: Vec3,
        val center: Vec3,
        val perp: Vec3,
        val end: Vec3,
        val endAlong: Double,
        val floorY: Double,
        val forward: ViewRotation,
        val back: ViewRotation,
        val stopsAtEnd: Boolean,
    )

    private val body get() = context.body
    private val player get() = body.player

    /**
     * The view turned towards, null before the first tick.
     */
    var view: ViewRotation? = null
        private set

    /**
     * The floor placed or aimed at this tick, null while only running or flying.
     */
    var acting: BlockPos? = null
        private set

    /**
     * @agent gemini-4-neon
     */
    fun clear() {
        view = null
        acting = null
    }

    /**
     * One tick along [bridge] of [steps], the view held [xRot] degrees below the horizon.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun tick(keys: MovementKeys, frameYRot: Float, steps: List<Step>, bridge: Bridge, xRot: Float): Movement {
        val geom = geometry(steps, bridge, xRot)
        val lateral = player.position().subtract(geom.center).dot(geom.perp) +
            player.deltaMovement.dot(geom.perp) * LATERAL_LEAD
        val pull = (lateral * LATERAL_GAIN).coerceIn(-MAX_LATERAL_PULL, MAX_LATERAL_PULL)
        keys.directionalInput = getDirectionalInputTowards(geom.way.subtract(geom.perp.scale(pull)), frameYRot)
        keys.jump = false
        keys.sneak = false
        acting = null

        val pending = (bridge.start until bridge.end).firstNotNullOfOrNull { index ->
            steps[index].places.firstOrNull { !check.isPlaced(it) }
        }
        val along = player.position().dot(geom.way)
        if (pending == null) {
            return finishLeg(keys, geom, geom.endAlong - along)
        }

        val edge = Vec3.atCenterOf(pending).dot(geom.way) - HALF_BLOCK
        val isPassing = along > edge + PASSING
        val grounded = player.onGround()
        val supported = grounded && Terrain.live(body.level, player.motionTraits()).isSupported(player.position())
        return when {
            supported && isPassing -> {
                keys.directionalInput = Input.EMPTY
                keys.sneak = true
                place(keys, pending, geom, edge)
                Movement(geom.end)
            }

            grounded && !supported && along >= edge -> {
                turn(geom.forward)
                keys.jump = true
                Movement(geom.end, sprint = true)
            }

            grounded -> groundStep(keys, geom, pending, edge, along)

            !isPassing && canLandSafely(keys, geom, edge) -> {
                turn(geom.forward)
                Movement(geom.end, sprint = !geom.stopsAtEnd || geom.endAlong - along > CORNER_BRAKE)
            }

            else -> airPlace(keys, frameYRot, geom, pending, edge, along)
        }
    }

    /** @agent claude-opus-5-6 */
    private fun geometry(steps: List<Step>, bridge: Bridge, xRot: Float): Geometry {
        val first = steps[bridge.start]
        val way = Vec3.atLowerCornerOf(first.to.subtract(first.from))
        val end = steps[bridge.end - 1].feet
        val beyond = bridge.to.offset(way.x.toInt(), 0, way.z.toInt())
        val stopsAtEnd = bridge.turnAfter != 0 ||
            steps.getOrNull(bridge.end) == null &&
            !Terrain.live(body.level, player.motionTraits()).isSupported(Vec3.atBottomCenterOf(beyond))
        return Geometry(
            bridge = bridge,
            way = way,
            center = Vec3.atBottomCenterOf(first.from),
            perp = Vec3(-way.z, 0.0, way.x),
            end = end,
            endAlong = end.dot(way),
            floorY = first.from.y.toDouble(),
            forward = ViewRotation(bridge.yRot, xRot),
            back = ViewRotation(Mth.wrapDegrees(bridge.yRot + HALF_TURN), xRot),
            stopsAtEnd = stopsAtEnd,
        )
    }

    private fun finishLeg(keys: MovementKeys, geom: Geometry, remaining: Double): Movement {
        turn(geom.forward)
        val braking = geom.stopsAtEnd && remaining < CORNER_STOP &&
            (!player.onGround() || player.deltaMovement.horizontalDistance() > STILL)
        if (braking) {
            keys.sneak = player.onGround()
            keys.directionalInput = Input.EMPTY
        }
        return Movement(geom.end, sprint = !geom.stopsAtEnd)
    }

    private fun groundStep(
        keys: MovementKeys,
        geom: Geometry,
        pending: BlockPos,
        edge: Double,
        along: Double,
    ): Movement {
        val nearEdge = along >= edge - RUN_UP
        val nearStop = geom.stopsAtEnd && geom.endAlong - along <= CORNER_BRAKE
        if (nearStop && nearEdge) {
            keys.sneak = true
            if (along >= edge - CORNER_PLACE_MARGIN) {
                keys.directionalInput = Input.EMPTY
                place(keys, pending, geom, edge)
            } else {
                turn(geom.back)
            }
            return Movement(geom.end, sprint = false)
        }
        val yRot = turn(geom.forward)
        val aligned = abs(Mth.wrapDegrees(yRot - geom.bridge.yRot)) < FACING
        if (nearEdge && !aligned) {
            keys.sneak = true
            keys.directionalInput = Input.EMPTY
            return Movement(geom.end, sprint = false)
        }
        keys.jump = nearEdge && aligned && !nearStop
        return Movement(geom.end, sprint = !nearStop)
    }

    private fun airPlace(
        keys: MovementKeys,
        frameYRot: Float,
        geom: Geometry,
        pending: BlockPos,
        edge: Double,
        along: Double,
    ): Movement {
        val droppingLate = player.deltaMovement.y < 0.0 &&
            player.y < geom.floorY + RECOVERY_HEIGHT &&
            along > edge + LATE_EDGE_MARGIN
        if (droppingLate) {
            keys.directionalInput = getDirectionalInputTowards(geom.way.scale(-1.0), frameYRot)
        }
        place(keys, pending, geom, edge)
        return Movement(geom.end)
    }

    private fun canLandSafely(keys: MovementKeys, geom: Geometry, edge: Double): Boolean {
        val minY = geom.floorY - LANDING_MARGIN
        val land = body.landingPosition(keys.toInput(sprint = true), FLIGHT_TICKS, minY) ?: return false
        val lateral = abs(land.subtract(geom.center).dot(geom.perp))
        return land.dot(geom.way) <= edge + SAFE_LAND_OVERHANG && lateral <= SAFE_LAND_LATERAL
    }

    /**
     * Faces back at the face [pending] is placed on, from where the eye is after this tick, and clicks it once the
     * crosshair is there; straight back while that face is still ahead of the eye.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun place(keys: MovementKeys, pending: BlockPos, geom: Geometry, edge: Double) {
        val eye = body.nextEyePosition(keys.toInput(sprint = false))
        val face = Vec3.atCenterOf(pending).subtract(geom.way.scale(HALF_BLOCK))
        val aim = if (eye.dot(geom.way) > edge) ViewRotation.fromVector(face.subtract(eye)) else geom.back
        turn(aim)
        actions.place(pending, ready = true, held = aim)
        acting = pending
    }

    /**
     * Turns towards [goal] as a flick eases out, and the yaw turned to.
     */
    private fun turn(goal: ViewRotation): Float {
        view = goal
        val turned = FLICK.turn(body.sentRotation, goal, LookPurpose.MOVEMENT)
        body.look(turned, LookPurpose.STEER)
        return turned.yRot
    }

    private companion object {
        const val HALF_BLOCK = 0.5
        const val HALF_TURN = 180f

        /**
         * Blocks before the end of the floor from which the jump goes.
         */
        const val RUN_UP = 0.3

        /**
         * Blocks past the face of a missing floor from which the player places it standing, having passed over it.
         */
        const val PASSING = 0.5

        /**
         * Degrees off the way of the bridge within which a jump still sprints forwards.
         */
        const val FACING = 45f
        const val FLIGHT_TICKS = 30
        const val LANDING_MARGIN = 0.01
        const val SAFE_LAND_OVERHANG = 0.08
        const val SAFE_LAND_LATERAL = 0.34
        const val LATERAL_LEAD = 2.5
        const val LATERAL_GAIN = 2.8
        const val MAX_LATERAL_PULL = 0.85
        const val RECOVERY_HEIGHT = 0.55
        const val LATE_EDGE_MARGIN = 0.1
        const val CORNER_BRAKE = 3.5
        const val CORNER_PLACE_MARGIN = 0.1
        const val CORNER_STOP = 1.2
        const val STILL = 0.12

        /**
         * A flick that eases out over a few ticks, with small corrections, such as pulling down onto the next face,
         * made in one tick.
         */
        val FLICK = Turning.eased(most = Turning.FLICK_TURN, share = 0.6f, least = 10f)
    }
}
