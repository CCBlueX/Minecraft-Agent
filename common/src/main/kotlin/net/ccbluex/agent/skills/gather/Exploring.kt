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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Fluid
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Walks about 40 blocks off to dry ground the level has loaded, as a player goes looking for what is not in sight: on
 * the way it went the last time, bending off a little each time, so it gets somewhere new rather than round the same
 * spot. Where only water lies around, it swims; wounded underground at night it tunnels on, out of reach of what
 * waits above. Whether it got there.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.explore(): Boolean = staysBelow() && tunnelOn() || exploreAbove()

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.exploreAbove(): Boolean {
    val player = body.player
    val level = body.level
    val random = navigator.random
    var water: BlockPos? = null
    repeat(8) { attempt ->
        if (!player.isAlive) return false
        val angle = wayToExplore(exploreAngle, attempt, random)
        val x = Mth.floor(player.x + cos(angle) * 40)
        val z = Mth.floor(player.z + sin(angle) * 40)
        if (!level.isLoaded(BlockPos(x, 0, z))) return@repeat
        val height = level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, x, z)
        if (height <= level.minY) return@repeat
        val ground = BlockPos(x, height - 1, z)
        if (!level.getFluidState(ground).isEmpty) {
            if (water == null && level.getFluidState(ground).type == Fluid.WATER) water = ground
            return@repeat
        }
        exploreAngle = angle
        return exploreTo(ground.above())
    }
    exploreAngle = Double.NaN
    return water?.let { exploreTo(it.above()) } == true
}

private fun Agent.staysBelow(): Boolean =
    depth() > DEEP && pickaxeTier() > 0 && body.level.isDarkOutside && body.player.health < STRONG

private suspend fun Agent.tunnelOn(): Boolean {
    listener.step("tunnelling on below the night")
    if (exploreAngle.isNaN()) exploreAngle = navigator.random.nextDouble(PI * 2)
    val ways = Direction.Plane.HORIZONTAL.sortedByDescending {
        cos(exploreAngle) * it.stepX + sin(exploreAngle) * it.stepZ
    }
    val side = ways.firstOrNull { digTunnel(it, NIGHT_TUNNEL) { true } > 0 }
    if (side != null) {
        exploreAngle = atan2(side.stepZ.toDouble(), side.stepX.toDouble())
        return true
    }
    val beyond = body.player.blockPosition().relative(ways.first(), CAVE_WIDTH)
    return crossCave(beyond) || climbAside(beyond)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private suspend fun Agent.exploreTo(pos: BlockPos): Boolean {
    listener.step("exploring towards ${pos.toShortString()}")
    if (depth() > DEEP) climbToSurface()
    val ending = goTo(Vec3.atBottomCenterOf(pos), 4.0)
    if (ending == Ending.UNREACHABLE) exploreAngle = (exploreAngle + PI / 2) % (PI * 2)
    return ending == Ending.ARRIVED
}

/**
 * The way to explore in radians: any without a [kept] one, else near it, further aside with every [attempt] that led
 * to water or unloaded ground.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun wayToExplore(kept: Double, attempt: Int, random: Random): Double =
    if (kept.isNaN()) random.nextDouble(PI * 2) else kept + random.nextGaussian() * (0.3 + attempt * 0.5)

/**
 * Walks within [radius] of the nearest block on the surface from 16 to 96 blocks away that [match] takes, which [what]
 * names in the log; false without any, wounded underground at night or when the
 * way was blocked. It goes to no place twice.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.walkToSurface(what: String, radius: Double, match: (BlockState) -> Boolean): Boolean {
    if (staysBelow()) return false
    val feet = body.player.blockPosition()
    val found = body.level.nearestOnSurface(feet, 96) { pos, state ->
        match(state) && (abs(pos.x - feet.x) > 16 || abs(pos.z - feet.z) > 16) &&
            walkedTo.none { it.distSqr(pos) < 256.0 }
    } ?: return false
    walkedTo += found
    listener.step("walking to $what at ${found.toShortString()}")
    if (depth() > DEEP) climbToSurface()
    return goTo(Vec3.atBottomCenterOf(found.above()), radius) == Ending.ARRIVED
}

/**
 * From here on down a walk to the surface starts straight up.
 */
private const val DEEP = 6
private const val NIGHT_TUNNEL = 24

/**
 * With this much health a player gets through a night above ground.
 */
private const val STRONG = 15f
