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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.BlockCache
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.BlockMap
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.isHurtByMagma
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.block.VoxelShape
import kotlin.math.abs

/**
 * What a run goes over: from a player at rest at [position] to [goal]. It faces [yRot] and turns by up to [maxTurn] a
 * tick, but any way before it starts.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Course(
    val terrain: Terrain,
    position: Vec3,
    yRot: Float,
    private val goal: Destination,
    traits: MotionTraits,
    private val maxFall: Int,
    viewStep: Float,
    maxTurn: Float,
) {

    constructor(
        terrain: Terrain,
        position: Vec3,
        yRot: Float,
        goal: NearDestination,
        traits: MotionTraits,
        maxFall: Int,
        viewStep: Float,
        maxTurn: Float,
    ) : this(terrain, position, yRot, goal as Destination, traits, maxFall, viewStep, maxTurn)

    /**
     * Exposes [terrain] to [PlayerMotion] with vanilla collision shapes for known hazards instead of the solid
     * blocking placeholder [Terrain.shape] uses for coarse pathfinding.
     *
     * @agent gemini-4-neon
     */
    private class MotionGrid(private val terrain: Terrain) : BlockGrid {
        override fun state(x: Int, y: Int, z: Int): BlockState = terrain.state(x, y, z)
        override fun shape(x: Int, y: Int, z: Int): VoxelShape {
            val s = terrain.state(x, y, z)
            return if (terrain.isKnown(x, y, z) && Terrain.isHazard(s)) {
                s.getCollisionShape(terrain.level, BlockPos(x, y, z))
            } else {
                terrain.shape(x, y, z)
            }
        }
    }

    val start = Runner(
        PlayerMotion(BlockCache(MotionGrid(terrain)), traits).also {
            it.reset(position, PlayerMotion.RESTING, onGround = true)
        },
        yRot,
        viewStep,
        maxTurn,
        nextTurn = 180f,
    )
    private var cachedField: Field? = null

    val field: Field
        get() = fieldWith(Field.PACE)

    /**
     * Builds the course [Field] once with heuristic [pace] and [waterScale], returning it thereafter.
     *
     * @agent gemini-4-neon
     */
    fun fieldWith(pace: Double, waterScale: Double = 1.0, allowWater: Boolean = true): Field =
        cachedField ?: Field(terrain, start.motion, goal, maxFall, pace, waterScale, allowWater)
            .also { cachedField = it }

    fun rebuildField(pace: Double, waterScale: Double, allowWater: Boolean): Field =
        Field(terrain, start.motion, goal, maxFall, pace, waterScale, allowWater).also { cachedField = it }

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
    private var lastPlainKey = Long.MIN_VALUE
    private var lastPlain = false
    private val finish = Finish.of(terrain, goal, canSwim)
    val goalCenterX: Double get() = finish.goalX
    val goalCenterZ: Double get() = finish.goalZ
    val outerMinX: Double get() = finish.outerMinX
    val outerMaxX: Double get() = finish.outerMaxX
    val outerMinZ: Double get() = finish.outerMinZ
    val outerMaxZ: Double get() = finish.outerMaxZ

    fun isOuterGoalY(y: Double): Boolean = finish.isOuterGoalY(y)

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, slides down
     * no honey and touches no hazard, fluid or unknown block.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        if (motion.landingFall > deepestFall || motion.isHurtByMagma()) return false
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
        val key = BlockPos.asLong(bx, by, bz)
        if (key == lastPlainKey) return lastPlain
        plain[bx, by, bz]?.let {
            lastPlainKey = key
            lastPlain = it
            return it
        }
        val ok = isPlainBox(bx, by, bz)
        plain[bx, by, bz] = ok
        lastPlainKey = key
        lastPlain = ok
        return ok
    }

    private fun isPlainBox(bx: Int, by: Int, bz: Int): Boolean {
        for (x in bx..bx + 1) for (y in by..by + 2) for (z in bz..bz + 1) {
            if (!isPlain(x, y, z) || terrain.isClimbable(x, y, z) || isHoney(x, y, z)) return false
        }
        return true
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
        for (x in Mth.floor(motion.x - REACH)..Mth.floor(motion.x + REACH)) {
            for (y in Mth.floor(motion.y - TOUCH)..Mth.floor(motion.y + PlayerMotion.HEIGHT)) {
                for (z in Mth.floor(motion.z - REACH)..Mth.floor(motion.z + REACH)) {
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
        val harmless = when {
            state.block === Blocks.MAGMA_BLOCK -> true
            y < feet && fluid.type.isSame(Fluids.LAVA) -> true
            else -> !Terrain.isHazard(state)
        }
        return harmless && fluidOk && notHoney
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
    fun goalHeading(motion: PlayerMotion): Float = finish.goalHeading(motion)

    /**
     * Horizontal yaw from [motion] towards the nearest point on the outer goal zone, falling back to [goalHeading].
     *
     * @agent gemini-4-neon
     */
    fun goalEdgeHeading(motion: PlayerMotion): Float = finish.goalEdgeHeading(motion)

    /**
     * Squared distance from [motion] to the goal center.
     *
     * @agent gemini-4-neon
     */
    fun goalDistanceSqr(motion: PlayerMotion): Double = finish.goalDistanceSqr(motion)

    /**
     * Estimated ticks remaining to reach the nearest point on the outer goal zone, accounting for velocity towards it.
     *
     * @agent gemini-4-neon
     */
    fun goalLeft(motion: PlayerMotion): Float = finish.goalLeft(motion)

    /**
     * Euclidean distance from ([x], [y], [z]) to the outer goal zone (0 inside it).
     *
     * @agent gemini-4-neon
     */
    fun outerGoalDistance(x: Double, y: Double, z: Double): Double = finish.outerGoalDistance(x, y, z)

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isAtGoal(motion: PlayerMotion): Boolean = finish.isAtGoal(motion)

    fun isInOuterGoal(motion: PlayerMotion): Boolean = finish.isInOuterGoal(motion.x, motion.y, motion.z)

    fun isInOuterGoal(x: Double, y: Double, z: Double): Boolean = finish.isInOuterGoal(x, y, z)

    fun outerEntryTick(run: Run): Int = finish.outerEntryTick(run)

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
        return resting.onGround || resting.isOnClimbable ||
            (resting.isInWater && !resting.eyeInWater) || (bounced && settleBounce(resting))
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

    companion object {
        private const val TOUCH = 1.0E-3
        private const val REACH = PlayerMotion.HALF_WIDTH + TOUCH
        private const val INSIDE = 1.0E-5
        private const val REST_TICKS = 40
        private const val BOUNCE_REST_TICKS = 80
        private const val MAX_CUSHION_FALL = 32.0
        private const val HONEY_TOP = 0.9375
        private val HONEY = Block.of("honey_block")

        /**
         * Earliest 1-based tick index where [run] enters the outer goal zone around [center] with [radius].
         *
         * @agent gemini-4-neon
         */
        fun outerEntryTick(run: Run, center: Vec3, radius: Double): Int = Finish.outerEntryTick(run, center, radius)

        /**
         * Earliest 1-based tick index where [run] enters [destination]'s outer goal zone.
         *
         * @agent gemini-4-neon
         */
        fun outerEntryTick(run: Run, destination: Destination): Int = Finish.outerEntryTick(run, destination)
    }
}
