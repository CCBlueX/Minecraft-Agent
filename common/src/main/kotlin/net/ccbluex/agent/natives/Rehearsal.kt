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

package net.ccbluex.agent.natives

import it.unimi.dsi.fastutil.longs.LongSets
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.navigation.walkingPace
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena

/**
 * Walks a step through air many times, which loads, links and compiles what the first tick of a player calls.
 *
 * @agent claude-opus-5-6
 */
internal fun rehearse(registry: NativeRegistry) {
    NativeWorld(registry, 0, 16).use { world ->
        world.putAir(0, 0, 0)
        val (from, to) = BlockPos(7, 4, 8) to BlockPos(8, 4, 8)
        val terrain = world.region(from, to).use {
            it.toTerrain(Arena.ofAuto(), MotionTraits.DEFAULT, canOpenDoors = true, registry.rules).also(::buildTerrain)
        }
        val (start, end) = Vec3.atBottomCenterOf(from) to Vec3.atBottomCenterOf(to)
        val step = Step(from, to, Move.TRAVERSE, end, emptyList(), emptyList(), emptyList(), cost = 1.0)
        val abilities = WalkAbilities(
            canBreak = false,
            canPlace = false,
            placeableBlocks = 0,
            canParkour = false,
            canSprint = true,
            safeFall = 3,
            waterFall = 20,
            breakTicks = { Double.POSITIVE_INFINITY },
            avoid = LongSets.EMPTY_SET,
        )
        val route = Route(start, listOf(step), canReach = true, abilities)
        val body = NativeBody()
        MotionTraits.DEFAULT.write(body.traits)
        val keys = MovementKeys()
        repeat(200) {
            world.region(from, to).use { it.updateTerrain(terrain) }
            terrain.isStraightWalkBlocked(start, end, stopDistance = 0.5, safeFall = 3)
            body.player.pos = start
            body.setView(0f, 0f, Turning.linear(Turning.CALM_TURN).walkingPace(), 0f, 0f)
            val follower = NativeFollower(route, FloatArray(0), terrain)
            follower.skipTo(0)
            follower.tick(terrain, body)
            body.press(keys, 0f)
        }
    }
}
