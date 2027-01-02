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

package net.ccbluex.agent.pathfinder

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.createWalkSearch
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path
import kotlin.test.assertNotNull

/**
 * The route searches a test runs with.
 *
 * @agent claude-opus-5-6
 */
enum class Searcher {
    KOTLIN {
        override fun terrain(world: TestWorld, canOpenDoors: Boolean) = world.terrain(canOpenDoors)

        override fun search(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            abilities: WalkAbilities,
            limits: Limits,
        ) = RouteSearch(terrain, start, goal, abilities, limits)
    },
    NATIVE {
        override fun terrain(world: TestWorld, canOpenDoors: Boolean): Terrain =
            Terrain(world.snapshot(), canOpenDoors = canOpenDoors)

        override fun search(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            abilities: WalkAbilities,
            limits: Limits,
        ): Search<Route> {
            assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
            return assertNotNull(createWalkSearch(terrain, start, goal, abilities, limits))
        }
    }, ;

    abstract fun terrain(world: TestWorld, canOpenDoors: Boolean = false): Terrain

    abstract fun search(
        terrain: Terrain,
        start: Vec3,
        goal: Destination,
        abilities: WalkAbilities,
        limits: Limits,
    ): Search<Route>
}
