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
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.BlockCache
import net.ccbluex.agent.simulation.BlockMap
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import kotlin.math.atan2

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
    private val plain = BlockMap<Boolean>()
    private val goalX = goal.center.x
    private val goalY = goal.center.y
    private val goalZ = goal.center.z
    private val goalRadiusSqr = goal.radius * goal.radius

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, climbs
     * nothing, slides down no honey and touches no hazard, fluid or unknown block.
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        val fall = maxOf(motion.landingFall, motion.peakY - motion.y)
        return fall <= deepestFall && (isAmongPlain(motion) || isUnharmed(motion))
    }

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
        if (terrain.isClimbable(Mth.floor(motion.x), Mth.floor(motion.y), Mth.floor(motion.z))) {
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

    private fun isBlockSafe(x: Int, y: Int, z: Int, feet: Int, motion: PlayerMotion): Boolean {
        val dry = y < feet || terrain.state(x, y, z).fluidState.isEmpty
        val notHoney = motion.onGround || motion.y >= y + HONEY_TOP || !isHoney(x, y, z)
        return isHarmless(x, y, z) && dry && notHoney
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
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isAtGoal(motion: PlayerMotion): Boolean = goalDistanceSqr(motion) < goalRadiusSqr

    /**
     * Whether a player as [motion] ends on the ground unharmed once it lets go of the keys.
     */
    fun canStop(motion: PlayerMotion): Boolean {
        val resting = motion.copy()
        repeat(REST_TICKS) {
            resting.tick(start.yRot, 0, 0, jump = false, sprint = false)
            if (!isSafe(resting)) return false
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
        const val HONEY_TOP = 0.9375
        val HONEY = Block.of("honey_block")
    }
}
