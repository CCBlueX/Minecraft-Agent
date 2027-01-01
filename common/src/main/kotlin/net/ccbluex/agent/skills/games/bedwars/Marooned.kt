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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.world.Level
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tracks when a Bed Wars agent is stranded away from its island with no way home and jumps into the void to respawn
 * while its bed stands. Never jumps off without a bed, and cancels the jump if it cannot leave the ground in time.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Marooned {

    private var stillAt: Vec3? = null
    private var stillSince = 0L
    private var strandedTicks = 0
    private var letGoSince = 0L

    /**
     * Whether the agent is marooned and should walk off to respawn; false once its bed is gone or recovery times out.
     */
    fun check(activities: Activities): Boolean {
        val agent = activities.agent
        if (!activities.team.isBedAlive) {
            reset(agent)
            return false
        }
        val tick = activities.tick
        if (agent.isLettingGo) {
            if (activities.self.onGround() && tick - letGoSince >= LET_GO_TIMEOUT) {
                reset(agent)
                activities.rethink()
                return false
            }
            return true
        }
        val here = activities.self.position()
        if (stillAt.let { it == null || here.distanceTo(it) > 2 }) {
            stillAt = here
            stillSince = tick
        }
        val away = !activities.isOnIsland() || activities.self.y < activities.team.spawn.y - BELOW_ISLAND
        val noWay = agent.navigator.isStranded || activities.wayHome.isLost(tick)
        val stuck = !activities.hasBlocks() || tick - stillSince > STUCK_TICKS
        val stranded = away && activities.self.onGround() && noWay && stuck
        strandedTicks = if (stranded) strandedTicks + 1 else 0
        return strandedTicks >= MAROONED_TICKS
    }

    /**
     * Walks off into the void along the nearest unobstructed drop, preferring away from the island on ties.
     *
     * @agent gemini-4-neon
     */
    fun letGo(activities: Activities) {
        val agent = activities.agent
        if (!agent.isLettingGo) {
            agent.isLettingGo = true
            letGoSince = activities.tick
            agent.decide("Jump off", 1.0, "marooned at ${activities.self.blockPosition()}")
            activities.cancel()
        }
        activities.goal = "Jumping off to respawn"
        agent.body.safeWalk = false
        val way = voidWay(activities)
        agent.press(getDirectionalInputTowards(way, agent.body.inputYRot), exact = true)
    }

    private fun voidWay(activities: Activities): Vec3 {
        val here = activities.self.position()
        val away = here.subtract(activities.team.spawn).horizontal()
        val fallback = if (away.lengthSqr() < 1.0E-3) Vec3(1.0, 0.0, 0.0) else away.normalize()
        val level = activities.level
        val terrain = activities.terrain()
        var bestDir: Vec3? = null
        var bestScore = Double.MAX_VALUE
        for (i in 0 until VOID_DIRS) {
            val angle = i * (2.0 * PI / VOID_DIRS)
            val dir = Vec3(cos(angle), 0.0, sin(angle))
            val dropDist = openDropDistance(level, terrain, here, dir) ?: continue
            val score = dropDist - dir.dot(fallback) * AWAY_TIE_BIAS
            if (score < bestScore) {
                bestScore = score
                bestDir = dir
            }
        }
        return bestDir ?: fallback
    }

    private fun openDropDistance(level: Level, terrain: Terrain, here: Vec3, dir: Vec3): Double? {
        for (step in 1..VOID_SCAN) {
            val probe = here.add(dir.scale(step.toDouble()))
            val pos = BlockPos.containing(probe)
            val blocked = isSolid(level, pos) && isSolid(level, pos.above())
            if (blocked) return null
            if (WayCost.isVoidBelow(terrain, probe.x, probe.y + 0.5, probe.z)) return step.toDouble()
        }
        return null
    }

    fun reset(agent: Agent) {
        agent.isLettingGo = false
        strandedTicks = 0
        stillAt = null
    }

    companion object {
        const val MAROONED_TICKS = 200
        const val STUCK_TICKS = 300
        const val LET_GO_TIMEOUT = 60L
        private const val BELOW_ISLAND = 8.0
        private const val VOID_DIRS = 8
        private const val VOID_SCAN = 10
        private const val AWAY_TIE_BIAS = 0.5
    }
}
