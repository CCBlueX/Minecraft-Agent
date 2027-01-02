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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import kotlin.math.min

/**
 * Tracks the active [Route] cursor, remaining block edits, step progress and look-ahead queries for [Follower].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class FollowerRoute(
    private val context: NavigationContext,
    private val check: StepCheck,
) {

    private val player get() = context.body.player

    var path: Route? = null
        private set
    var index = 0

    val step: Step?
        get() = path?.steps?.getOrNull(index)

    val isFinished: Boolean
        get() = path != null && step == null

    var remainingBreaks = emptyList<BlockPos>()
        private set
    var remainingPlaces = emptyList<BlockPos>()
        private set

    var progress = StepProgress()

    val building: Boolean
        get() = step?.builds == true || path?.steps?.getOrNull(index + 1)?.builds == true

    val nextBlock: BlockPos?
        get() {
            val steps = path?.steps ?: return null
            for (step in steps.subList(min(index, steps.size), min(index + 2, steps.size))) {
                val pending = step.breaks.firstOrNull { !check.isCleared(it) }
                    ?: step.places.firstOrNull { !check.isPlaced(it) }
                if (pending != null) {
                    return pending
                }
            }
            return null
        }

    val bridgeAhead: Int
        get() {
            val steps = path?.steps ?: return 0
            val start = if (steps.getOrNull(index)?.isBridge == true) index else index + 1
            return runEnd(steps, start) - start
        }

    /**
     * @agent gemini-4-neon
     */
    val swimAhead: List<Step>
        get() {
            val steps = path?.steps ?: return emptyList()
            val limit = min(index + 3, steps.size)
            val start = (index until limit).firstOrNull { steps[it].move == Move.SWIM } ?: return emptyList()
            return steps.drop(start).takeWhile { it.move == Move.SWIM }
        }

    val ahead: List<Vec3>
        get() {
            val points = path?.points ?: return emptyList()
            return points.subList(min(index + 1, points.size), points.size)
        }

    fun follow(path: Route, startIndex: Int) {
        this.path = path
        index = startIndex
        stepChanged()
    }

    fun clear() {
        path = null
        index = 0
        stepChanged()
    }

    fun resetProgress() {
        progress = StepProgress()
    }

    /**
     * Whether the player left the path. Blocks it placed carry it ahead of [index] until the server confirmed them.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun isOffPath(): Boolean {
        val path = path ?: return false
        if (step == null || !player.isStable) return false
        var at = index
        while (path.isOffPath(at, player.position())) {
            val places = path.steps[at].places
            val isBuilt = places.isNotEmpty() && places.all(check::isPlaced)
            if (!isBuilt || ++at == path.steps.size) return true
        }
        return false
    }

    fun advance() {
        val path = path ?: return
        val start = index
        while (index < path.steps.size && check.isReached(path.steps[index], path.steps.getOrNull(index + 1))) {
            index++
        }
        index = check.skipAhead(path, index)
        if (index != start) {
            reached(path.steps, start)
            stepChanged()
        }
    }

    fun reached(steps: List<Step>, start: Int) {
        for (i in start until min(index, steps.size)) {
            context.listener.stepReached(i, steps[i].to)
        }
    }

    fun stepChanged() {
        progress = StepProgress()
        val remaining = path?.steps.orEmpty().drop(index)
        remainingBreaks = remaining.flatMap(Step::breaks)
        remainingPlaces = remaining.flatMap(Step::places)
    }

    fun lookAhead(target: Vec3, position: Vec3, distance: Double): Vec3? =
        path?.lookAhead(index, target, position, distance)

    fun pointAhead(position: Vec3, distance: Double): Vec3? = path?.pointAhead(index, position, distance)

    fun turnAhead(distance: Double): Float = path?.turnAhead(index, player.position(), distance) ?: 0f
}
