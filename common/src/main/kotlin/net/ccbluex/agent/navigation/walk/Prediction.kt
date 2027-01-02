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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.forwardImpulse
import net.ccbluex.agent.navigation.strafeImpulse
import net.ccbluex.agent.navigation.withKeys
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Half
import net.ccbluex.agent.world.entity.Player

private const val RISE_MARGIN = 0.01
private const val JUMP_REACH = 1.5
private const val PREDICT_TICKS = 20
private const val FLOAT_HEIGHT = 1.0

/**
 * Whether [mover] jumps on [step]: up a rise in reach, up ladders and out of water level with it; never up stairs,
 * which a player walks up a half block at a time.
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 */
internal fun wantsJump(step: Step, mover: Player): Boolean =
    !leadsOntoStairs(step, mover.level()) && wantsJump(step, mover.position(), mover.isStable, mover.isInWater)

/**
 * Whether [mover] should jump on [step], checking [clearance] overhead only on dry ground unless [hopping].
 *
 * @agent gemini-4-neon
 */
internal fun shouldJump(step: Step, mover: Player, hopping: Boolean): Boolean {
    if (mover.isInWater) {
        return wantsJump(step, mover)
    }
    if (wantsJump(step, mover)) {
        return !mover.onGround() || mover.isHeadClear(maxOf(0.0, step.feet.y - mover.y))
    }
    return hopping && (!mover.onGround() || mover.isHeadClear(1.0))
}

/**
 * Whether a jump from here rises [clearance] blocks before anything over the head stops it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Player.isHeadClear(clearance: Double): Boolean {
    if (clearance <= 0.0) {
        return true
    }
    val box = boundingBox
    return level().noBlockCollision(
        this,
        AABB(box.minX, box.maxY, box.minZ, box.maxX, box.maxY + clearance, box.maxZ),
    )
}

/**
 * Whether [step] leads onto stairs set the right way up, at its feet or under them: the step up walks onto them,
 * and a jump there is never needed. Sprint jumps up a stair ramp were set back by a server's anti-cheat.
 *
 * @agent claude-opus-5-5
 */
internal fun leadsOntoStairs(step: Step, level: BlockGetter): Boolean {
    val feet = BlockPos.containing(step.feet)
    return isWalkableStair(level.getBlockState(feet)) || isWalkableStair(level.getBlockState(feet.below()))
}

/**
 * @agent claude-opus-5-5
 */
internal fun isWalkableStair(state: BlockState): Boolean =
    state.block.`is`(BlockKind.STAIRS) && state.getValue(BlockStateProperties.HALF) == Half.BOTTOM

/**
 * Whether a mover at [position], [stable] or [inWater], jumps on [step]. Water that falls past the step would carry
 * it up as long as it jumps, so it does not once it floats above the step.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L414-L427)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun wantsJump(step: Step, position: Vec3, stable: Boolean, inWater: Boolean): Boolean {
    val keepsLevel = step.to.y >= step.from.y && position.y < step.feet.y + FLOAT_HEIGHT
    return when (step.move) {
        Move.SWIM -> keepsLevel
        Move.CLIMB_UP -> true
        Move.CLIMB_DOWN, Move.FALL, Move.DOWNWARD -> false
        else -> {
            val rises = step.feet.y - position.y > Terrain.STEP_HEIGHT + RISE_MARGIN
            val inReach = position.horizontalDistanceTo(step.feet) < JUMP_REACH
            (rises && inReach && stable) || (inWater && keepsLevel)
        }
    }
}

/**
 * Whether walking on with [keys] and [movement] gets closer to where it aims, moved as the game moves the player.
 * A walk that the terrain holds up is given up right away instead of after the stuck ticks. Without
 * [BodyTraits.exactSimulation][net.ccbluex.agent.navigation.BodyTraits.exactSimulation], the walk is predicted with
 * [PlayerMotion] over the live terrain instead of the game's player movement.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L251-L273)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun NavigationContext.getsAhead(
    keys: MovementKeys,
    frameYRot: Float,
    step: Step,
    movement: Movement,
): Boolean {
    val aim = movement.target?.takeUnless { movement.dive } ?: return true
    val closer = body.player.position().distanceTo(aim) - PROGRESS
    return if (body.traits.exactSimulation) {
        simulatesAhead(
            keys = keys,
            frameYRot = frameYRot,
            step = step,
            movement = movement,
            aim = aim,
            closer = closer,
        )
    } else {
        movesAhead(
            keys = keys,
            frameYRot = frameYRot,
            step = step,
            movement = movement,
            aim = aim,
            closer = closer,
        )
    }
}

/**
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L251-L273)
 *
 * @agent gemini-4-neon
 */
private fun NavigationContext.simulatesAhead(
    keys: MovementKeys,
    frameYRot: Float,
    step: Step,
    movement: Movement,
    aim: Vec3,
    closer: Double,
): Boolean {
    val sprint = movement.sprint
    val simulated = body.simulate(
        SimulatedInput(keys.toInput(sprint), forceStayOnGroundSurface = movement.safeWalk),
        frameYRot,
    )

    repeat(PREDICT_TICKS) {
        simulated.tick()
        val position = simulated.predictedPos
        if (position.distanceTo(aim) < closer) {
            return true
        }
        val jump = shouldJump(step, simulated.player, hopping = false)
        val next = centerInput(position, aim, frameYRot).withKeys(jump, keys.sneak, sprint)
        simulated.input = SimulatedInput(next, forceStayOnGroundSurface = movement.safeWalk)
    }
    return false
}

/**
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L251-L273)
 *
 * @agent gemini-4-neon
 */
private fun NavigationContext.movesAhead(
    keys: MovementKeys,
    frameYRot: Float,
    step: Step,
    movement: Movement,
    aim: Vec3,
    closer: Double,
): Boolean {
    val terrain = Terrain.live(body.level)
    if (isUnsupportedByMotion(step, terrain)) {
        return true
    }
    val sprint = movement.sprint
    val state = PlayerMotion(terrain, MotionTraits.capture(body.player))
    state.reset(body.player)
    var input = keys.toInput(sprint)

    repeat(PREDICT_TICKS) {
        state.tick(frameYRot, input.forwardImpulse, input.strafeImpulse, input.jump, sprint, keys.sneak)
        val position = state.position
        if (position.distanceTo(aim) < closer) {
            return true
        }
        val jump = wantsJump(step, position, stable = state.onGround, inWater = false)
        input = centerInput(position, aim, frameYRot).withKeys(jump, keys.sneak, sprint)
    }
    return false
}

/**
 * Water buoyancy, climbables and scaffolding tops are outside [PlayerMotion], so those steps rely on live progress
 * instead of a land-only prediction.
 *
 * @agent gemini-4-neon
 */
private fun NavigationContext.isUnsupportedByMotion(step: Step, terrain: Terrain): Boolean =
    body.player.isInWater || body.player.onClimbable() || step.move in UNSIMULATED_MOVES ||
        terrain.isOnScaffolding(body.player.position()) || terrain.isOnScaffolding(step.feet)

private val UNSIMULATED_MOVES = setOf(Move.SWIM, Move.CLIMB_UP, Move.CLIMB_DOWN)
