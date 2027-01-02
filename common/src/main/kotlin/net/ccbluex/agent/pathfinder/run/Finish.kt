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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * Where a run to [destination] ends: in the [area] its feet have to be in.
 *
 * @agent claude-opus-5-6
 */
internal class Finish(private val destination: Destination) {

    private val area = when (destination) {
        is NearDestination -> around(destination.center, destination.radius)
        is BoxDestination -> destination.feet
        else -> destination.ends.map { around(it, 1.0) }.reduce(AABB::minmax).let { ends ->
            blocks(ends.inflate(15.0)).filter(destination::isGoal).map(::AABB).fold(ends, AABB::minmax)
        }
    }

    fun isReached(motion: PlayerMotion): Boolean = motion.y <= area.maxY && motion.y >= area.minY &&
        motion.x >= area.minX && motion.x <= area.maxX && motion.z >= area.minZ && motion.z <= area.maxZ &&
        destination.isReached(motion.position)

    /**
     * The shortest way on the level from [motion] into the area.
     */
    fun wayFrom(motion: PlayerMotion): Vec3 = Vec3(
        Mth.clamp(motion.x, area.minX, area.maxX) - motion.x, 0.0, Mth.clamp(motion.z, area.minZ, area.maxZ) - motion.z,
    )

    /**
     * The spots to run to, for a box in the air also where a flight gets into it.
     */
    fun spots(spots: Spots): List<Spot> = blocks(area).filter(destination::isGoal).mapNotNull {
        spots.at(it.x, it.y, it.z) ?: if (destination is BoxDestination) spots.inAir(it.x, it.y, it.z) else null
    }.toList()

    private companion object {
        fun blocks(area: AABB): Sequence<BlockPos> = BlockPos.betweenClosed(
            BlockPos.containing(area.minX, area.minY, area.minZ), BlockPos.containing(area.maxX, area.maxY, area.maxZ),
        ).asSequence()

        fun around(center: Vec3, reach: Double): AABB =
            AABB.ofSize(center, reach * 2.0, reach * 2.0, reach * 2.0)
    }
}
