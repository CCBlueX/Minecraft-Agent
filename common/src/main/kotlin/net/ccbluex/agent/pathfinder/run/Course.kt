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
 * tick, but any way before it starts. Without [riskyJumps] it only flies over ground a player may fall on. Not
 * thread-safe, a [copy] is for another thread; they share the [field], which has to be done before.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Course(
    private val terrain: Terrain,
    private val position: Vec3,
    private val yRot: Float,
    private val goal: Destination,
    private val traits: MotionTraits,
    private val maxFall: Int,
    private val viewStep: Float,
    private val maxTurn: Float,
    private val riskyJumps: Boolean = true,
    field: Field? = null,
) {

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
    private val ground = if (riskyJumps) null else Ground(terrain, maxFall)
    val finish = Finish(goal)
    val field: Field = field ?: Field(terrain, start.motion, finish, maxFall, ground)

    /**
     * The deepest fall taken. 1.8 rounds the damage of a fall up, later versions down, so nearly a block more is free.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    val deepestFall = if (traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.95
    private val canClimb = traits.mechanics != Mechanics.V1_8
    private val canSwim = canClimb
    private val plain = BlockMap<Boolean>()
    private var lastPlainKey = Long.MIN_VALUE
    private var lastPlain = false

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, slides down
     * no honey and touches no hazard, fluid or unknown block.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        val fallen = motion.peakY - motion.y
        val isTooDeep = motion.landingFall > deepestFall ||
            fallen > deepestFall && (fallen > MAX_CUSHION_FALL || !isNearCushion(motion))
        return !isTooDeep && !motion.isHurtByMagma() && (isAmongPlain(motion) || isUnharmed(motion)) &&
            (motion.onGround || ground == null || ground.isBelow(motion.x, motion.y, motion.z))
    }

    fun copy(): Course = Course(
        Terrain(terrain.level), position, yRot, goal, traits, maxFall, viewStep, maxTurn, riskyJumps, field,
    )

    /**
     * Whether [motion] is near a block that takes the harm of a deep fall.
     *
     * @agent gemini-4-neon
     */
    fun isNearCushion(motion: PlayerMotion): Boolean = field.isNearCushion(motion.x, motion.z)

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

    private companion object {
        const val TOUCH = 1.0E-3
        const val REACH = PlayerMotion.HALF_WIDTH + TOUCH
        const val INSIDE = 1.0E-5
        const val REST_TICKS = 40
        const val BOUNCE_REST_TICKS = 80
        const val MAX_CUSHION_FALL = 32.0
        const val HONEY_TOP = 0.9375
        val HONEY = Block.of("honey_block")
    }
}
