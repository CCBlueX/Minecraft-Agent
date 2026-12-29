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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.intersects
import net.ccbluex.agent.simulation.BlockCache
import net.ccbluex.agent.simulation.BlockMap
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Fluids
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * What a run goes over: from a player at rest at [position] to [goal]. It faces [yRot] and turns by up to [maxTurn] a
 * tick, but any way before it starts.
 *
 * @agent claude-opus-5-6
 */
internal class Course(
    private val terrain: Terrain,
    position: Vec3,
    yRot: Float,
    private val goal: NearDestination,
    traits: MotionTraits,
    private val maxFall: Int,
    viewStep: Float,
    maxTurn: Float,
) {

    val start = Runner(
        PlayerMotion(BlockCache(terrain), traits).also { it.reset(position, PlayerMotion.RESTING, onGround = true) },
        yRot,
        viewStep,
        maxTurn,
        nextTurn = 180f,
    )
    private var cachedField: Field? = null

    val field: Field
        get() = fieldWith(Field.PACE)

    /**
     * Builds the course [Field] once with heuristic [pace], returning it thereafter.
     *
     * @agent gemini-4-neon
     */
    fun fieldWith(pace: Double): Field =
        cachedField ?: Field(terrain, start.motion, goal, maxFall, pace).also { cachedField = it }

    /**
     * The deepest fall taken. 1.8 rounds the damage of a fall up, later versions down, so nearly a block more is free.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    val deepestFall = if (traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.95
    private val canClimb = traits.mechanics != Mechanics.V1_8
    private val canSwim = traits.mechanics != Mechanics.V1_8
    private val plain = BlockMap<Boolean>()
    private val goalX = goal.center.x
    private val goalY = goal.center.y
    private val goalZ = goal.center.z
    private val goalRadius = goal.radius
    private val goalRadiusSqr = goal.radius * goal.radius
    private val outerGoalRadiusSqr = (goal.radius + PlayerMotion.HALF_WIDTH) * (goal.radius + PlayerMotion.HALF_WIDTH)
    private val innerGoalRadiusSqr = computeInnerGoalRadiusSqr(goal.radius)

    /**
     * @agent gemini-4-neon
     */
    private fun computeInnerGoalRadiusSqr(radius: Double): Double {
        if (radius <= INNER_GOAL_RADIUS) return radius * radius
        val gx = Mth.floor(goalX)
        val gy = Mth.floor(goalY)
        val gz = Mth.floor(goalZ)
        val standTop = terrain.standHeight(gx, gy, gz).takeIf { !it.isNaN() }
            ?: terrain.standHeight(gx, gy - 1, gz).takeIf { !it.isNaN() }
            ?: terrain.standHeight(gx, gy - 2, gz).takeIf { !it.isNaN() }
            ?: return radius * radius
        if (abs(standTop - goalY) > minOf(radius, MAX_INNER_GOAL_DY)) return radius * radius
        val clear = terrain.isClear(terrain.box(goalX, standTop, goalZ))
        val supported = terrain.isSupported(Vec3(goalX, standTop, goalZ))
        val fluidAt = terrain.state(gx, Mth.floor(standTop), gz).fluidState
        val safeFluid = fluidAt.isEmpty || (canSwim && fluidAt.type.isSame(Fluids.WATER))
        return if (clear && supported && safeFluid && !terrain.isHazard(gx, gy, gz)) {
            INNER_GOAL_RADIUS * INNER_GOAL_RADIUS
        } else {
            radius * radius
        }
    }

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, slides down
     * no honey and touches no hazard, fluid or unknown block.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        if (motion.landingFall > deepestFall) return false
        val fallen = motion.peakY - motion.y
        if (fallen > deepestFall) {
            val nearCushion = cachedField?.isNearCushion(motion.x, motion.z) == true
            if (!nearCushion || fallen > MAX_CUSHION_FALL) return false
        }
        return isAmongPlain(motion) || isUnharmed(motion)
    }

    /**
     * Whether [motion] is near a fall-reducing block where extended air drops are allowed.
     *
     * @agent gemini-4-neon
     */
    fun isNearCushion(motion: PlayerMotion): Boolean = cachedField?.isNearCushion(motion.x, motion.z) == true

    /**
     * Whether nothing near could harm or hold a player, wherever in these blocks it is.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun isAmongPlain(motion: PlayerMotion): Boolean {
        val bx = Mth.floor(motion.x - REACH)
        val by = Mth.floor(motion.y - TOUCH)
        val bz = Mth.floor(motion.z - REACH)
        plain[bx, by, bz]?.let { return it }
        var ok = true
        outer@ for (x in bx..bx + 1) {
            for (y in by..by + 2) {
                for (z in bz..bz + 1) {
                    if (!isPlain(x, y, z) || terrain.isClimbable(x, y, z) || isHoney(x, y, z)) {
                        ok = false
                        break@outer
                    }
                }
            }
        }
        plain[bx, by, bz] = ok
        return ok
    }

    /**
     * Whether a player as [motion] is in no fluid and touches nothing else that harms or holds it, not even beside the
     * block it stands on: the game lets a player fall on by itself, so lava and magma just below harm it as well.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun isUnharmed(motion: PlayerMotion): Boolean {
        if (!canClimb && terrain.isClimbable(Mth.floor(motion.x), Mth.floor(motion.y), Mth.floor(motion.z))) {
            return false
        }
        val feet = Mth.floor(motion.y + INSIDE)
        val minX = Mth.floor(motion.x - REACH)
        val minY = Mth.floor(motion.y - TOUCH)
        val minZ = Mth.floor(motion.z - REACH)
        val maxX = Mth.floor(motion.x + REACH)
        val maxY = Mth.floor(motion.y + PlayerMotion.HEIGHT)
        val maxZ = Mth.floor(motion.z + REACH)
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                for (z in minZ..maxZ) {
                    if (!isBlockSafe(x = x, y = y, z = z, feet = feet, motion = motion)) return false
                }
            }
        }
        return true
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun isBlockSafe(x: Int, y: Int, z: Int, feet: Int, motion: PlayerMotion): Boolean {
        if (!terrain.isKnown(x, y, z)) return false
        val state = terrain.state(x, y, z)
        val fluid = state.fluidState
        val fluidOk = y < feet || fluid.isEmpty || (canSwim && fluid.type.isSame(Fluids.WATER))
        val notHoney = motion.onGround || motion.y >= y + HONEY_TOP || state.block !== HONEY
        val harmless = if (y < feet && fluid.type.isSame(Fluids.LAVA)) {
            !motion.onGround || hasSolidSupport(motion, y)
        } else {
            !Terrain.isHazard(state)
        }
        return harmless && fluidOk && notHoney
    }

    /**
     * Whether a real non-hazard block under [motion]'s footprint supports it at [motion.y] on layer [y], ensuring the
     * player is not standing on the solid placeholder shape [Terrain] gives lava.
     *
     * @agent gemini-4-neon
     */
    private fun hasSolidSupport(motion: PlayerMotion, y: Int): Boolean {
        val hw = PlayerMotion.HALF_WIDTH - INSIDE
        val probe = AABB(
            minX = motion.x - hw, minY = motion.y - TOUCH, minZ = motion.z - hw,
            maxX = motion.x + hw, maxY = motion.y, maxZ = motion.z + hw,
        )
        for (sx in Mth.floor(probe.minX)..Mth.floor(probe.maxX)) {
            for (sz in Mth.floor(probe.minZ)..Mth.floor(probe.maxZ)) {
                val s = terrain.state(sx, y, sz)
                if (Terrain.isHazard(s) || !s.fluidState.isEmpty) continue
                val shape = terrain.shape(sx, y, sz)
                if (!shape.isEmpty && shape.intersects(sx, y, sz, probe) &&
                    s.block.friction == PlayerMotion.PLAIN_FRICTION && s.block.speedFactor == 1f
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun isPlain(x: Int, y: Int, z: Int): Boolean =
        isHarmless(x, y, z) && terrain.state(x, y, z).fluidState.isEmpty

    private fun isHarmless(x: Int, y: Int, z: Int): Boolean = terrain.isKnown(x, y, z) && !terrain.isHazard(x, y, z)

    private fun isHoney(x: Int, y: Int, z: Int): Boolean = terrain.state(x, y, z).block === HONEY

    /**
     * Horizontal yaw from [motion] directly towards the goal center.
     *
     * @agent gemini-4-neon
     */
    fun goalHeading(motion: PlayerMotion): Float =
        (atan2(-(goalX - motion.x), goalZ - motion.z) * Mth.RAD_TO_DEG).toFloat()

    /**
     * Squared distance from [motion] to the goal center.
     *
     * @agent gemini-4-neon
     */
    fun goalDistanceSqr(motion: PlayerMotion): Double {
        val dx = motion.x - goalX
        val dy = motion.y - goalY
        val dz = motion.z - goalZ
        return dx * dx + dy * dy + dz * dz
    }

    /**
     * Estimated ticks remaining to reach the goal center directly, accounting for velocity towards it.
     *
     * @agent gemini-4-neon
     */
    fun goalLeft(motion: PlayerMotion): Float {
        val dx = goalX - motion.x
        val dz = goalZ - motion.z
        val dist = sqrt(dx * dx + dz * dz)
        val toward = if (dist > 1.0E-4) (motion.deltaX * dx + motion.deltaZ * dz) / dist else 0.0
        return ((dist - toward * Lane.SPEED_WORTH) * Field.PACE).toFloat()
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isAtGoal(motion: PlayerMotion): Boolean {
        val dx = motion.x - goalX
        val dz = motion.z - goalZ
        val horizSqr = dx * dx + dz * dz
        if (horizSqr >= innerGoalRadiusSqr) return false
        val dy = motion.y - goalY
        return horizSqr + dy * dy < goalRadiusSqr
    }

    /**
     * Whether [motion] lies inside the caller's outer goal zone (horizontal radius [goalRadius] covering standing,
     * jumping and dropping heights around the goal).
     *
     * @agent gemini-4-neon
     */
    fun isInOuterGoal(motion: PlayerMotion): Boolean = isInOuterGoal(motion.x, motion.y, motion.z)

    /**
     * Whether ([x], [y], [z]) lies inside the caller's outer goal zone.
     *
     * @agent gemini-4-neon
     */
    fun isInOuterGoal(x: Double, y: Double, z: Double): Boolean {
        val dx = x - goalX
        val dz = z - goalZ
        if (dx * dx + dz * dz >= outerGoalRadiusSqr) return false
        val dy = y - goalY
        return dy >= -goalRadius && dy <= goalRadius + PlayerMotion.HEIGHT
    }

    /**
     * Earliest 1-based tick index where [run] enters the outer goal zone, or [run]'s length if only on the last tick.
     *
     * @agent gemini-4-neon
     */
    fun outerEntryTick(run: Run): Int {
        val ticks = run.ticks
        for (i in ticks.indices) {
            val p = ticks[i].position
            if (isInOuterGoal(p.x, p.y, p.z)) return i + 1
        }
        return ticks.size
    }

    /**
     * Whether a player as [motion] comes to rest safely on the ground or a climbable once it lets go of the keys,
     * waiting longer when landing bounces on a slime or bed.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun canStop(motion: PlayerMotion): Boolean {
        val resting = motion.copy()
        var bounced = false
        repeat(REST_TICKS) {
            resting.tick(start.yRot, 0, 0, jump = false, sprint = false)
            if (!isSafe(resting)) return false
            if (resting.onGround && resting.deltaY > 0.0) bounced = true
        }
        return resting.onGround ||
            resting.isOnClimbable ||
            (resting.isInWater && !resting.eyeInWater) ||
            (bounced && settleBounce(resting))
    }

    /**
     * @agent gemini-4-neon
     */
    private fun settleBounce(resting: PlayerMotion): Boolean {
        repeat(BOUNCE_REST_TICKS) {
            resting.tick(start.yRot, 0, 0, jump = false, sprint = false)
            if (!isSafe(resting)) return false
            if (resting.onGround && abs(resting.deltaY) < 0.1) return true
        }
        return resting.onGround
    }

    private companion object {
        const val TOUCH = 1.0E-3
        const val REACH = PlayerMotion.HALF_WIDTH + TOUCH

        /**
         * How deep a player has to be in a block for the game to notice.
         */
        const val INSIDE = 1.0E-5
        const val REST_TICKS = 40
        const val BOUNCE_REST_TICKS = 80
        const val MAX_CUSHION_FALL = 32.0
        const val INNER_GOAL_RADIUS = 0.52
        const val MAX_INNER_GOAL_DY = 1.15
        const val HONEY_TOP = 0.9375
        val HONEY = Block.of("honey_block")
    }
}
