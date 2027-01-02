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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs

/**
 * What one player did in the last [MAX_TICKS] ticks, a [Sample] a tick, oldest first.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L160-L197), [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L27-L194)
 *
 * @agent claude-opus-5-6
 */
internal class Trail {

    private val samples = ArrayDeque<Sample>(MAX_TICKS)
    private lateinit var moved: Sample
    lateinit var player: Player
        private set

    var momentum = Momentum()
        private set

    val size: Int get() = samples.size
    val last: Sample get() = samples.last()
    val staleTicks: Int get() = last.tick - moved.tick

    fun add(player: Player, sample: Sample) {
        this.player = player
        if (size > 0 && last.pos.distanceToSqr(sample.pos) > TELEPORT_DISTANCE_SQR) {
            samples.clear()
        }
        if (size == 0) {
            momentum = Momentum()
            moved = sample
        } else if (sample.pos.distanceToSqr(moved.pos) > SAME_PLACE_SQR) {
            momentum = momentum.after(moved, sample)
            moved = sample
        }
        samples.addLast(sample)
        if (samples.size > MAX_TICKS) {
            samples.removeFirst()
        }
    }

    val isHovering: Boolean
        get() {
            if (size < HOVER_TICKS) {
                return false
            }
            val recent = samples.subList(size - HOVER_TICKS, size)
            return recent.none { it.onGround } && recent.maxOf { it.pos.y } - recent.minOf { it.pos.y } < 0.5
        }

    val isFresh: Boolean get() = staleTicks == 0 || staleTicks >= REST_TICKS

    val recentRise: Double get() = abs(last.pos.y - back(4).pos.y)

    /**
     * What it moved a tick on average in the last second.
     */
    val average: Vec3
        get() {
            val first = back(20)
            return last.pos.subtract(first.pos).horizontal().scale(1.0 / maxOf(4, last.tick - first.tick))
        }

    /**
     * How far its view turned in the last ticks.
     */
    val turn: Float get() = Mth.wrapDegrees(last.yRot - back(4).yRot)

    /**
     * Its view never turned, as that of some NPCs or one that was never sent.
     */
    val isViewFrozen: Boolean get() = samples.all { it.yRot == last.yRot && it.xRot == last.xRot }

    val stillTicks: Int
        get() = last.tick - samples.subList(maxOf(0, size - 45), size).asReversed()
            .takeWhile { it.pos.horizontalDistanceTo(last.pos) <= 0.03 && abs(it.pos.y - last.pos.y) <= 0.05 }
            .last().tick

    val jumps: Int
        get() = (maxOf(2, size - 36) until size).count {
            rise(it) > 0.22 * samples[it].traits.jumpShare && rise(it - 1) <= 0.06
        }

    private fun rise(index: Int): Double = samples[index].pos.y - samples[index - 1].pos.y

    private fun back(ticks: Int): Sample = samples[maxOf(0, size - 1 - ticks)]

    companion object {
        const val REST_TICKS = 4
        private const val MAX_TICKS = 45
        private const val HOVER_TICKS = 15
        private const val TELEPORT_DISTANCE_SQR = 9.0
        private const val SAME_PLACE_SQR = 1.0E-10
    }
}
