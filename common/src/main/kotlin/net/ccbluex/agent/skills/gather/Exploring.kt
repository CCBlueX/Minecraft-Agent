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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.Heightmap
import java.util.Random
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Walks about 40 blocks off to dry ground the level has loaded, as a player goes looking for what is not in sight: on
 * the way it went the last time, bending off a little each time, so it gets somewhere new rather than round the same
 * spot; whether the walk got going.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.explore(): Boolean {
    val player = body.player
    val level = body.level
    val random = ThreadLocalRandom.current()
    repeat(8) { attempt ->
        if (!player.isAlive) return false
        val angle = wayToExplore(exploreAngle, attempt, random)
        val x = Mth.floor(player.x + cos(angle) * 40)
        val z = Mth.floor(player.z + sin(angle) * 40)
        if (!level.isLoaded(BlockPos(x, 0, z))) return@repeat
        val height = level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, x, z)
        if (height <= level.minY) return@repeat
        val ground = BlockPos(x, height - 1, z)
        if (!level.getFluidState(ground).isEmpty) return@repeat
        exploreAngle = angle
        listener.step("exploring towards ${ground.above().toShortString()}")
        val ending = goTo(Vec3.atBottomCenterOf(ground.above()), 4.0)
        if (ending == Ending.ARRIVED) return true
        if (ending == Ending.UNREACHABLE) exploreAngle = (angle + PI / 2) % (PI * 2)
        return false
    }
    exploreAngle = Double.NaN
    return false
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
