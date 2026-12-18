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
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import kotlin.math.abs
import kotlin.math.min

/**
 * How close to the feet point of a step counts as there.
 */
internal const val REACH_HORIZONTAL = 0.35
private const val REACH_VERTICAL = 0.6
private const val ASCEND_CLEAR_MARGIN = 0.15

/**
 * Whether the steps of a path are done: their blocks changed and the player where they lead.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L606-L633), [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L526-L542)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 */
internal class StepCheck(private val context: NavigationContext, private val actions: BlockActions) {

    private val player get() = context.body.player
    private val level get() = context.body.level

    fun isReached(step: Step, next: Step?): Boolean {
        val built = step.places.all(::isPlaced) && step.places.none(actions::isUnconfirmed)
        if (!step.breaks.all(::isCleared) || !built || !step.opens.all(::isOpen)) {
            return false
        }

        val position = player.position()
        val block = BlockPos.containing(position)
        if (step.jump != null) {
            return isJumpReached(step, next, block)
        }
        val close = position.horizontalDistanceTo(step.feet) < REACH_HORIZONTAL &&
            abs(position.y - step.feet.y) < REACH_VERTICAL
        val passed = canPassThrough(step, position.y) && hasPassed(step, position)
        return close || passed || player.isStable && next != null && block == step.to && continuesStraight(step, next)
    }

    private fun isJumpReached(step: Step, next: Step?, block: BlockPos): Boolean {
        val support = player.mainSupportingBlockPos
        val landedAtTarget = block == step.to || support == step.to || support == step.to.below()
        val landedPastOnContinuation = next != null && next.isPlain && next.to.y == step.to.y &&
            (block == next.to || support == next.to || support == next.to.below())
        return player.onClimbable() && block == step.to ||
            player.onGround() && (landedAtTarget || landedPastOnContinuation)
    }

    private fun canPassThrough(step: Step, y: Double): Boolean {
        val clearedAscend = step.isPlainAscend && y >= step.feet.y - ASCEND_CLEAR_MARGIN
        return step.isPlain || step.isBridge || step.isStepDown || clearedAscend
    }

    /**
     * The step after the plain (or simple 1-block step-up/drop) one from [index] whose block the player stands in,
     * as a shortcut or sprint-hop can land past intermediate steps; [index] when there is none.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun skipAhead(path: Route, index: Int): Int {
        if (!player.onGround()) {
            return index
        }
        val block = BlockPos.containing(player.position())
        val startStep = path.steps.getOrNull(index)
        return if (startStep?.jump != null) {
            skipJumpAhead(path, index, startStep, block)
        } else {
            skipWalkAhead(path, index, block)
        }
    }

    private fun skipJumpAhead(path: Route, index: Int, startStep: Step, block: BlockPos): Int {
        for (i in index until min(path.steps.size, index + SHORTCUT_STEPS)) {
            val s = path.steps[i]
            if (i > index && (!s.isPlain || s.to.y != startStep.to.y)) {
                break
            }
            val near = s.to.y == block.y &&
                abs(s.to.x - block.x) <= 1 && abs(s.to.z - block.z) <= 1 &&
                (s.to.x == block.x || s.to.z == block.z)
            if (near) {
                return i + 1
            }
        }
        return index
    }

    private fun skipWalkAhead(path: Route, index: Int, block: BlockPos): Int {
        for (i in index until min(path.steps.size, index + SHORTCUT_STEPS)) {
            val step = path.steps[i]
            if (!step.isPlain && !step.isStepDown && !step.isPlainAscend) {
                return index
            }
            if (step.to == block) {
                return i + 1
            }
        }
        return index
    }

    private val Step.isStepDown: Boolean
        get() = move == Move.FALL && from.y - to.y == 1 && !builds && opens.isEmpty() && jump == null

    private val Step.isPlainAscend: Boolean
        get() = move == Move.ASCEND && to.y - from.y == 1 && !builds && opens.isEmpty() && jump == null

    fun isCleared(pos: BlockPos) =
        level.getBlockState(pos).getCollisionShape(level, pos).isEmpty && !actions.isDugUnconfirmed(pos)

    fun isPlaced(pos: BlockPos) = !level.getBlockState(pos).canBeReplaced()

    fun isOpen(pos: BlockPos): Boolean = level.getBlockState(pos).isOpenOrGone
}
