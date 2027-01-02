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
import net.ccbluex.agent.math.Direction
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

/**
 * What a run goes over: from a player at rest at [position] to [goal]. It faces [yRot] and turns by up to [maxTurn] a
 * tick, but any way before it starts. Without [riskyJumps] it only flies over ground a player may fall on. Not
 * thread-safe, a [copy] is for another thread; they share the [field], which has to be done before.
 *
 * @agent claude-opus-5-6
 */
internal class Course(
    private val terrain: Terrain,
    private val position: Vec3,
    private val yRot: Float,
    private val goal: NearDestination,
    private val traits: MotionTraits,
    private val maxFall: Int,
    private val viewStep: Float,
    private val maxTurn: Float,
    private val riskyJumps: Boolean = true,
    field: Field? = null,
) {

    private val ground = if (riskyJumps) null else Ground(terrain, maxFall)

    val start = Runner(
        PlayerMotion(BlockCache(terrain), traits).also { it.reset(position, PlayerMotion.RESTING, onGround = true) },
        yRot,
        viewStep,
        maxTurn,
        nextTurn = 180f,
    )
    val field: Field = field ?: Field(terrain, start.motion, goal, maxFall, ground)

    /**
     * The deepest fall taken. 1.8 rounds the damage of a fall up, later versions down, so half a block more is free.
     */
    private val deepestFall = if (traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.5
    private val plain = BlockMap<Boolean>()

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, climbs
     * nothing, slides down no honey and touches no hazard, fluid or unknown block.
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        val fall = maxOf(motion.landingFall, motion.peakY - motion.y)
        return fall <= deepestFall && (isAmongPlain(motion) || isUnharmed(motion)) &&
            (motion.onGround || ground == null || ground.isBelow(motion.x, motion.y, motion.z))
    }

    fun copy(): Course = Course(
        Terrain(terrain.level), position, yRot, goal, traits, maxFall, viewStep, maxTurn, riskyJumps, field,
    )

    /**
     * Whether nothing near could harm or hold a player, wherever in these blocks it is.
     */
    private fun isAmongPlain(motion: PlayerMotion): Boolean {
        val x = Mth.floor(motion.x - REACH)
        val y = Mth.floor(motion.y - TOUCH)
        val z = Mth.floor(motion.z - REACH)
        return plain[x, y, z] ?: BlockPos.betweenClosed(BlockPos(x, y, z), BlockPos(x + 1, y + 2, z + 1))
            .all { isPlain(it.x, it.y, it.z) && !terrain.isClimbable(it.x, it.y, it.z) && !isHoney(it.x, it.y, it.z) }
            .also { plain[x, y, z] = it }
    }

    /**
     * Whether a player as [motion] is in no fluid and touches nothing else that harms or holds it, not even beside the
     * block it stands on: the game lets a player fall on by itself, so lava and magma just below harm it as well.
     */
    private fun isUnharmed(motion: PlayerMotion): Boolean {
        if (terrain.isClimbable(Mth.floor(motion.x), Mth.floor(motion.y), Mth.floor(motion.z))) {
            return false
        }
        val feet = Mth.floor(motion.y + INSIDE)
        val lowest = BlockPos.containing(motion.x - REACH, motion.y - TOUCH, motion.z - REACH)
        val highest = BlockPos.containing(motion.x + REACH, motion.y + PlayerMotion.HEIGHT, motion.z + REACH)
        return BlockPos.betweenClosed(lowest, highest).all {
            isHarmless(it.x, it.y, it.z) &&
                (it.y < feet || terrain.state(it.x, it.y, it.z).fluidState.isEmpty) &&
                (motion.onGround || !isHoney(it.x, it.y, it.z) ||
                    motion.y >= it.y + terrain.shape(it.x, it.y, it.z).max(Direction.Axis.Y))
        }
    }

    private fun isPlain(x: Int, y: Int, z: Int): Boolean =
        isHarmless(x, y, z) && terrain.state(x, y, z).fluidState.isEmpty

    private fun isHarmless(x: Int, y: Int, z: Int): Boolean = terrain.isKnown(x, y, z) && !terrain.isHazard(x, y, z)

    private fun isHoney(x: Int, y: Int, z: Int): Boolean = terrain.state(x, y, z).block === HONEY

    fun isAtGoal(motion: PlayerMotion): Boolean = motion.position.closerThan(goal.center, goal.radius)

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
        val HONEY = Block.of("honey_block")
    }
}
