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
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.terrain.Terrain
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
private const val TOP_CLIMB_SLACK = 0.01

/**
 * Whether the steps of a path are done: their blocks changed and the player where they lead.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L606-L633), [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L526-L542)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class StepCheck(private val context: NavigationContext, private val actions: BlockActions) {

    private val player get() = context.body.player
    private val level get() = context.body.level

    /**
     * @agent claude-opus-5-5
     * @agent claude-fable-5-2
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun isReached(step: Step, next: Step?): Boolean {
        if (!isBlockWorkDone(step)) {
            return false
        }

        val position = player.position()
        val block = BlockPos.containing(position)
        if (step.jump != null) {
            return isJumpReached(step, block)
        }

        if (position.horizontalDistanceTo(step.feet) < REACH_HORIZONTAL) {
            if (isTopClimb(step, next)) {
                return position.y >= step.feet.y - TOP_CLIMB_SLACK
            }
            if (abs(position.y - step.feet.y) < REACH_VERTICAL) {
                return true
            }
        }

        if (canPassThrough(step, next) && hasPassed(step, position)) {
            return true
        }

        return player.isStable && next != null && block == step.to && continuesStraight(step, next)
    }

    private fun isBlockWorkDone(step: Step): Boolean {
        val built = step.places.all(::isPlaced) && step.places.none(actions::isUnconfirmed)
        return step.breaks.all(::isCleared) && built && step.opens.all(::isOpen)
    }

    private fun isJumpReached(step: Step, block: BlockPos): Boolean {
        val lands = player.onGround() && block.y == step.to.y && player.boundingBox.intersects(AABB(step.to))
        return lands || player.onClimbable() && block == step.to
    }

    private fun isTopClimb(step: Step, next: Step?): Boolean =
        step.move == Move.CLIMB_UP && next?.move != Move.CLIMB_UP &&
            !Terrain.live(level).isClimbable(step.to.x, step.to.y, step.to.z)

    /**
     * Whether [step] is done once the player is past it, without touching its block. A block one down is landed on
     * when a jump or a deeper fall is [next].
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canPassThrough(step: Step, next: Step?): Boolean =
        step.isPlain || step.isBridge ||
            step.isWalk && step.move == Move.FALL && (next == null || next.isWalk)

    /**
     * The step after the one from [index] whose block the player stands in, as shortcuts and jumps pass the blocks of
     * plain steps, also one block up or down; [index] when there is none.
     *
     * @agent claude-opus-5-5
     * @agent claude-fable-5-2
     * @agent gemini-4-neon
     */
    fun skipAhead(path: Route, index: Int): Int {
        if (!player.onGround()) {
            return index
        }

        val block = BlockPos.containing(player.position())
        for (i in index until min(path.steps.size, index + SHORTCUT_STEPS)) {
            val step = path.steps[i]
            if (!step.isWalk) {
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
