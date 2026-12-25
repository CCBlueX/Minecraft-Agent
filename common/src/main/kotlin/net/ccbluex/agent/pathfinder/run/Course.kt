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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block

/**
 * What a run goes over: from a player at rest at [position] to [goal]. It faces [yRot], but may turn any way before it
 * starts.
 *
 * @agent claude-opus-5-6
 */
internal class Course(
    private val terrain: Terrain,
    position: Vec3,
    yRot: Float,
    private val goal: NearDestination,
    traits: MotionTraits,
    maxFall: Int,
    viewStep: Float,
) {

    val start = Runner(
        PlayerMotion(terrain, traits).also { it.reset(position, PlayerMotion.RESTING, onGround = true) },
        yRot,
        viewStep,
        nextTurn = 180f,
    )
    val field by lazy { Field(terrain, start.motion, goal, maxFall) }

    /**
     * The deepest fall taken. 1.8 rounds the damage of a fall up, later versions down, so half a block more is free.
     */
    private val deepestFall = if (traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.5
    private val plain = LongOpenHashSet()

    /**
     * Whether the game moves a player as [motion] tells and it takes no harm: it does not fall too deep, climbs
     * nothing, slides down no honey and touches no hazard, fluid or unknown block.
     */
    fun isSafe(motion: PlayerMotion): Boolean {
        val isClimbing = terrain.isClimbable(Mth.floor(motion.x), Mth.floor(motion.y), Mth.floor(motion.z))
        return !isClimbing && maxOf(motion.landingFall, motion.peakY - motion.y) <= deepestFall && isOnPlain(motion)
    }

    private fun isOnPlain(motion: PlayerMotion): Boolean {
        val reach = PlayerMotion.HALF_WIDTH + TOUCH
        for (x in Mth.floor(motion.x - reach)..Mth.floor(motion.x + reach)) {
            for (z in Mth.floor(motion.z - reach)..Mth.floor(motion.z + reach)) {
                for (y in Mth.floor(motion.y - TOUCH)..Mth.floor(motion.y + PlayerMotion.HEIGHT)) {
                    if (!isPlain(motion, x, y, z)) return false
                }
            }
        }
        return true
    }

    private fun isPlain(motion: PlayerMotion, x: Int, y: Int, z: Int): Boolean {
        val key = BlockPos.asLong(x, y, z)
        if (plain.contains(key)) return true
        val state = terrain.state(x, y, z)
        return when {
            !terrain.isKnown(x, y, z) || terrain.isHazard(x, y, z) || !state.fluidState.isEmpty -> false
            state.block === HONEY -> motion.onGround || motion.y >= y + HONEY_TOP
            else -> plain.add(key)
        }
    }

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
        const val REST_TICKS = 40
        const val HONEY_TOP = 0.9375
        val HONEY = Block.of("honey_block")
    }
}
