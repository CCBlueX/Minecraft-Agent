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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativePassage
import net.ccbluex.agent.natives.NativeSnapshot
import net.ccbluex.agent.natives.nativeOrNull
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.glide.Controls
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.pathfinder.glide.Rockets
import net.ccbluex.agent.pathfinder.glide.Steering
import net.ccbluex.agent.pathfinder.level.BlockRegion
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Level
import kotlin.math.ceil
import kotlin.math.max

/**
 * A [Passage] through the blocks of [level] as they are. The native library steers it over a copy of the blocks
 * around the player, taken again once they change or the player nears its edge. Without the library, when that fails
 * and until the first route, it is steered in Kotlin: the search for that route has made the library know the game's
 * blocks, which takes too long for the thread of the game.
 *
 * @agent claude-opus-5-6
 */
internal class LivePassage(
    override val target: Vec3,
    private val rockets: Rockets,
    private val clearance: Double,
    landsAtTarget: Boolean,
    private val level: () -> Level,
) : Steering {

    private val kotlin = Passage(target, rockets, clearance, landsAtTarget) { Terrain.live(level()) }
    private var native: NativePassage? = null
    private var hasFailed = false
    private val margin = ceil(clearance) + NEAR
    private var copied: BlockRegion? = null
    private var ticks = 0
    private var copiedAt = 0
    private var followed: Pair<Route, Boolean>? = null

    val route: List<Vec3> get() = kotlin.route
    val drift: Double get() = native?.drift ?: kotlin.drift
    val remaining: Double get() = native?.remaining ?: kotlin.remaining
    val isNative: Boolean get() = native != null

    var landsAtTarget: Boolean by kotlin::landsAtTarget

    fun follow(route: Route, reachesTarget: Boolean) {
        followed = route to reachesTarget
        kotlin.follow(route, reachesTarget)
        if (native == null && !hasFailed && NativeLibrary.isAvailable) {
            native = nativeOrNull { NativePassage(target, rockets, clearance, landsAtTarget) }
        }
        withNative { passage ->
            passage.landsAtTarget = landsAtTarget
            passage.follow(route, reachesTarget)
        }
    }

    fun blockChanged(pos: BlockPos) {
        if (copied?.contains(pos) == true) copied = null
    }

    override fun steer(position: Vec3, deltaMovement: Vec3, traits: MotionTraits): Controls {
        ticks++
        if (native == null) return kotlin.steer(position, deltaMovement, traits)
        return withNative { steer(it, position, deltaMovement, traits) } ?: run {
            followRest(position)
            kotlin.steer(position, deltaMovement, traits)
        }
    }

    /**
     * Lets the Kotlin one, which has not steered so far, follow what is left of the route from [position].
     */
    private fun followRest(position: Vec3) {
        val (route, reachesTarget) = followed ?: return
        val next = route.points.zipWithNext().withIndex().minByOrNull { (_, ends) ->
            val way = ends.second.subtract(ends.first)
            val share = position.subtract(ends.first).dot(way) / max(way.lengthSqr(), 1.0E-9)
            ends.first.fma(share.coerceIn(0.0, 1.0), way).distanceToSqr(position)
        }?.index ?: return
        val rest = listOf(position) + route.points.drop(next + 1)
        kotlin.follow(Route(position, rest, route.canReach), reachesTarget)
    }

    private fun steer(passage: NativePassage, position: Vec3, deltaMovement: Vec3, traits: MotionTraits): Controls? {
        val reach = (deltaMovement.length() + FASTER).coerceIn(SLOWEST, FASTEST) * Passage.HORIZON_TICKS + margin
        val isCurrent = copied?.let { it.holds(position, reach) } == true && ticks - copiedAt < KEPT_TICKS
        if (!isCurrent) {
            val region = region(position, reach + AHEAD)
            val blocks = with(region) { level().snapshot(minX, minY, minZ, maxX, maxY, maxZ) }
            passage.show(blocks as? NativeSnapshot ?: error("${blocks.javaClass.name} has no native copy"), traits)
            copied = region
            copiedAt = ticks
        }
        passage.landsAtTarget = landsAtTarget
        return passage.steer(position, deltaMovement, traits)
    }

    /**
     * What [use] gives; null from the first time the library fails.
     */
    private fun <A : Any> withNative(use: (NativePassage) -> A?): A? {
        val passage = native ?: return null
        return nativeOrNull { use(passage) } ?: run {
            hasFailed = true
            native = null
            null
        }
    }

    private fun BlockRegion.holds(position: Vec3, reach: Double): Boolean {
        val wanted = region(position, reach)
        return wanted.minX >= minX && wanted.minY >= minY && wanted.minZ >= minZ &&
            wanted.maxX <= maxX && wanted.maxY <= maxY && wanted.maxZ <= maxZ
    }

    private fun region(position: Vec3, reach: Double) = BlockRegion(
        Mth.floor(position.x - reach), Mth.floor(position.y - reach), Mth.floor(position.z - reach),
        Mth.floor(position.x + reach), Mth.floor(position.y + reach), Mth.floor(position.z + reach),
    )

    private companion object {
        /**
         * Blocks a tick the glide may get faster while it is flown ahead, and the speeds a copy is made for.
         */
        const val FASTER = 0.3
        const val SLOWEST = 1.7
        const val FASTEST = 4.0
        const val NEAR = 2.0
        const val AHEAD = 24.0
        const val KEPT_TICKS = 20
    }
}
