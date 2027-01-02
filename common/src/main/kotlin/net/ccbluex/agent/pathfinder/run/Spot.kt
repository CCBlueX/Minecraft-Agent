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

import kotlin.math.floor

/**
 * A block of [friction], [speedFactor], [bounce] and [fallScale] to land on, standing at [top] with [room] above the
 * head, about [left] ticks from the goal by way of [next].
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Spot(
    val x: Int,
    val y: Int,
    val z: Int,
    val top: Double,
    val room: Double,
    val friction: Float,
    val speedFactor: Float,
    val bounce: Float = 0f,
    val fallScale: Float = 1f,
    val damageModifier: Float = 1f,
    val isClimbable: Boolean = false,
    val isWater: Boolean = false,
    val isSurfaceWater: Boolean = false,
    val isBubbleUp: Boolean = false,
    val isMagma: Boolean = false,
    val launchFriction: Float = friction,
    val canIceBoost: Boolean = false,
    val centerX: Double = x + 0.5,
    val centerZ: Double = z + 0.5,
) {
    /**
     * Whether a fall onto it hurts less than one onto stone.
     */
    val isCushion = fallScale < 1f || damageModifier < 1f
    var left = Float.MAX_VALUE
    var next: Spot? = null
    var isDone = false

    @Volatile
    var targets: List<Spot>? = null

    /**
     * Ticks the way on from here takes longer than its hops tell, as a run got stuck here.
     */
    var delay = 0f

    /**
     * How deep a fall onto it hurts no more than one of [maxDrop] onto stone.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun deepestDrop(maxDrop: Double): Double =
        if (fallScale <= 0f) Double.POSITIVE_INFINITY else softened(maxDrop, damageModifier) / fallScale

    fun reset() {
        left = Float.MAX_VALUE
        next = null
        isDone = false
        targets = null
    }

    companion object {
        /**
         * The room above the head below which a jump soon hits the ceiling and lands again.
         */
        const val HEADHITTER_ROOM = 0.55

        /**
         * The fall onto a block that deals [damageModifier] of the damage that is as harmless as [maxDrop] onto stone:
         * the part of the last block that is rounded off counts more often.
         */
        fun softened(maxDrop: Double, damageModifier: Float): Double =
            if (damageModifier == 1f) maxDrop else floor(maxDrop) + (maxDrop - floor(maxDrop)) / damageModifier
    }
}
