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
import net.ccbluex.agent.natives.SharedSnapshot
import net.ccbluex.agent.natives.SteeredPassage
import net.ccbluex.agent.natives.createAirwaySearch
import net.ccbluex.agent.natives.createFlightSearch
import net.ccbluex.agent.natives.createGlideSearch
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.flight.RouteSearch
import net.ccbluex.agent.pathfinder.glide.AirwaySearch
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.pathfinder.glide.Rockets
import net.ccbluex.agent.pathfinder.glide.Steering
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path
import kotlin.test.assertNotNull
import net.ccbluex.agent.pathfinder.glide.Route as GlideRoute
import net.ccbluex.agent.pathfinder.glide.RouteSearch as GlideRouteSearch

/**
 * A passage with what a test reads of it.
 *
 * @agent claude-opus-5-6
 */
class Pilot(steering: Steering, val follow: (Route) -> Unit, val drift: () -> Double, val remaining: () -> Double) :
    Steering by steering

/**
 * The searches through the air a test runs with.
 *
 * @agent claude-opus-5-6
 */
enum class Flyer {
    KOTLIN {
        override fun terrain(world: TestWorld) = world.terrain()

        override fun flight(terrain: Terrain, start: Vec3, goal: Destination, abilities: FlyAbilities, limits: Limits) =
            RouteSearch(terrain, start, goal, abilities, limits)

        override fun airway(terrain: Terrain, start: Vec3, goal: Destination, clearance: Double, limits: Limits) =
            AirwaySearch(terrain, start, goal, clearance, limits)

        override fun glide(terrain: Terrain, start: Vec3, goal: Vec3, radius: Double, abilities: GlideAbilities) =
            GlideRouteSearch(terrain, start, goal, radius, abilities)

        override fun passage(terrain: Terrain, goal: Vec3, clearance: Double, landsAtTarget: Boolean): Pilot {
            val passage = Passage(goal, Rockets(0, 0), clearance, landsAtTarget) { terrain }
            return Pilot(passage, { passage.follow(it) }, { passage.drift }, { passage.remaining })
        }
    },
    NATIVE {
        override fun terrain(world: TestWorld): Terrain {
            assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
            return Terrain(world.snapshot())
        }

        override fun flight(terrain: Terrain, start: Vec3, goal: Destination, abilities: FlyAbilities, limits: Limits) =
            assertNotNull(createFlightSearch(terrain, start, goal, abilities, limits))

        override fun airway(terrain: Terrain, start: Vec3, goal: Destination, clearance: Double, limits: Limits) =
            assertNotNull(createAirwaySearch(terrain, start, goal, clearance, limits))

        override fun glide(terrain: Terrain, start: Vec3, goal: Vec3, radius: Double, abilities: GlideAbilities) =
            assertNotNull(createGlideSearch(terrain, start, goal, radius, abilities))

        override fun passage(terrain: Terrain, goal: Vec3, clearance: Double, landsAtTarget: Boolean): Pilot {
            val passage = SteeredPassage(goal, Rockets(0, 0), clearance, landsAtTarget)
            passage.show(terrain.level as SharedSnapshot)
            return Pilot(passage, { passage.follow(it) }, passage::drift, passage::remaining)
        }
    }, ;

    abstract fun terrain(world: TestWorld): Terrain

    abstract fun flight(
        terrain: Terrain,
        start: Vec3,
        goal: Destination,
        abilities: FlyAbilities,
        limits: Limits,
    ): Search<Route>

    abstract fun airway(
        terrain: Terrain,
        start: Vec3,
        goal: Destination,
        clearance: Double,
        limits: Limits,
    ): Search<Route>

    abstract fun glide(
        terrain: Terrain,
        start: Vec3,
        goal: Vec3,
        radius: Double,
        abilities: GlideAbilities,
    ): Search<GlideRoute>

    abstract fun passage(terrain: Terrain, goal: Vec3, clearance: Double, landsAtTarget: Boolean): Pilot
}
