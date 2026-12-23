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
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import kotlin.math.abs
import kotlin.math.min

/**
 * How close to the feet point of a step counts as there.
 */
internal const val REACH_HORIZONTAL = 0.35
private const val REACH_VERTICAL = 0.6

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

    /**
     * @agent claude-opus-5-5
     * @agent claude-fable-5-2
     * @agent gemini-4-neon
     */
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

    /**
     * Whether the jump of [step] landed on its block, or on that of the level step behind it.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun isJumpReached(step: Step, next: Step?, block: BlockPos): Boolean {
        val behind = next?.takeIf { it.isPlain && it.to.y == step.to.y }
        return player.onClimbable() && block == step.to ||
            player.onGround() && (standsOn(step.to, block) || behind != null && standsOn(behind.to, block))
    }

    private fun standsOn(pos: BlockPos, block: BlockPos): Boolean {
        val support = player.mainSupportingBlockPos
        return block == pos || support == pos || support == pos.below()
    }

    /**
     * Whether [step] is done once the player at height [y] is past it, without touching its block.
     *
     * @agent gemini-4-neon
     */
    private fun canPassThrough(step: Step, y: Double): Boolean =
        step.isPlain || step.isBridge || step.isPlainFall(1) || step.isPlainAscend && y >= step.feet.y - 0.15

    /**
     * The step after the one from [index] whose block the player stands in, as shortcuts and hops land past plain
     * steps, also one block up or down; [index] when there is none.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun skipAhead(path: Route, index: Int): Int {
        if (!player.onGround()) {
            return index
        }
        val block = BlockPos.containing(player.position())
        val step = path.steps.getOrNull(index)
        return if (step?.jump != null) skipJump(path, index, step, block) else skipWalk(path, index, block)
    }

    /**
     * Past [jump] and the level steps behind it, also when the player landed right beside one of them.
     *
     * @agent gemini-4-neon
     */
    private fun skipJump(path: Route, index: Int, jump: Step, block: BlockPos): Int {
        for (i in index until min(path.steps.size, index + SHORTCUT_STEPS)) {
            val step = path.steps[i]
            if (i > index && (!step.isPlain || step.to.y != jump.to.y)) {
                break
            }
            if (step.to.y == block.y && step.to.distManhattan(block) <= 1) {
                return i + 1
            }
        }
        return index
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun skipWalk(path: Route, index: Int, block: BlockPos): Int {
        for (i in index until min(path.steps.size, index + SHORTCUT_STEPS)) {
            val step = path.steps[i]
            if (!step.isPlain && !step.isPlainFall(1) && !step.isPlainAscend) {
                return index
            }
            if (step.to == block) {
                return i + 1
            }
        }
        return index
    }

    fun isCleared(pos: BlockPos) =
        level.getBlockState(pos).getCollisionShape(level, pos).isEmpty && !actions.isDugUnconfirmed(pos)

    fun isPlaced(pos: BlockPos) = !level.getBlockState(pos).canBeReplaced()

    fun isOpen(pos: BlockPos): Boolean = level.getBlockState(pos).isOpenOrGone
}
