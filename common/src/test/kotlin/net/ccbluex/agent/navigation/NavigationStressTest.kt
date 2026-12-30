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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.walk.V1_8TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.glide.RouteSearch as GlideRouteSearch
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.StageDestination
import net.ccbluex.agent.pathfinder.walk.RouteSearch as WalkRouteSearch
import net.ccbluex.agent.pathfinder.walkAbilities
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Stress tests for hard terrain: multi-turn void-corner parkour under 150ms latency, low-ceiling overhang jumps,
 * long-distance staged wall-and-canyon routing, and high-altitude archway glide landings.
 *
 * @agent gemini-4-neon
 */
internal class NavigationStressTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `multi-turn 90-degree void-corner parkour passes under 150ms latency`() {
        val world = TestWorld().apply {
            // +X leg, 90-degree turn to +Z, then 90-degree turn to -X over void
            val pads = listOf(
                0 to 0, 3 to 0, 6 to 0,
                6 to 3, 6 to 6,
                3 to 6, 0 to 6,
            )
            for ((x, z) in pads) set(x, 24, z, TestWorld.STONE)
        }
        val opts = Options(canParkour = true, riskyJumps = true)
        val failure = V1_8TestBody.runWalk(
            world = world,
            start = Vec3(0.5, 25.0, 0.5),
            goal = Vec3(0.5, 25.0, 6.5),
            lowest = 23.5,
            options = opts,
            latencyMillis = 150,
        )
        assertEquals(null, failure, "Multi-turn void corner parkour failed: $failure")
    }

    @Test
    fun `steep overhang low-ceiling parkour clears 3-high ceiling without head-bumping into void`() {
        val world = TestWorld().apply {
            fill(-1, 24, -1, 1, 24, 1)
            set(3, 24, 0, TestWorld.STONE)
            set(5, 24, 0, TestWorld.STONE)
            fill(7, 24, -1, 9, 24, 1)
            // 3-high ceiling (y=28 leaves 3 blocks air: 25, 26, 27) over the gaps
            fill(2, 28, -1, 6, 28, 1)
        }
        val opts = Options(canParkour = true, riskyJumps = true)
        val failure = V1_8TestBody.runWalk(
            world = world,
            start = Vec3(0.5, 25.0, 0.5),
            goal = Vec3(8.5, 25.0, 0.5),
            lowest = 23.5,
            options = opts,
            latencyMillis = 100,
        )
        assertEquals(null, failure, "Overhang parkour failed: $failure")
    }

    @Test
    fun `staged long-distance routing crosses canyon detour and high wall cleanly`() {
        val world = TestWorld()
            .fill(-4, 20, -25, 110, 20, 25)
            // Deep canyon at x=25..28 with a narrow stone bridge at z=12..14
            .fill(25, 20, -25, 28, 20, 25, AIR)
            .fill(25, 20, 12, 28, 20, 14)
            // High barrier wall at x=55 with an opening at z=-10..-8
            .fill(55, 21, -25, 55, 26, 25)
            .fill(55, 21, -10, 55, 24, -8, AIR)
        val terrain = world.terrain()
        val abilities = walkAbilities(canParkour = true)
        val limits = Limits(maxLength = 40.0, maxVisitedNodes = 30_000, maxComputeNanos = Long.MAX_VALUE)

        var here = feet(0, 21, 0)
        val goal = feet(95, 21, 0)
        var stages = 0
        while (here.distanceTo(goal) > 2.5 && stages < 8) {
            val dest = if (StageDestination.isNeeded(world, here, goal, 36.0)) {
                StageDestination(NearDestination(goal, 1.5), here, 36.0, terrain)
            } else {
                NearDestination(goal, 1.5)
            }
            val route = found(WalkRouteSearch(terrain, here, dest, abilities, limits).advanceToEnd(2000))
            val end = route.steps.last().to
            here = Vec3.atBottomCenterOf(end)
            stages++
        }
        assertTrue(here.distanceTo(goal) <= 2.5, "Staged canyon+wall route stalled at $here after $stages stages")
    }

    @Test
    fun `glide routes cleanly over tall ridge and through elevated canyon gap to landing pad`() {
        val world = TestWorld()
            .fill(-8, 0, -30, 90, 0, 30)
            .fill(-1, 1, -1, 1, 50, 1)
            // Tall barrier wall at x=35 with an open window from y=22..38, z=-6..6
            .fill(35, 1, -30, 35, 65, 30)
            .fill(35, 22, -6, 35, 38, 6, AIR)
        val start = feet(0, 51, 0)
        val goal = feet(75, 1, 0)
        val abilities = GlideAbilities(rockets = 4, rocketTicks = 20, glideTicks = Int.MAX_VALUE)
        val path = found(GlideRouteSearch(world.terrain(), start, goal, 1.0, abilities).advanceToEnd(1500))

        assertTrue(path.landing.distanceTo(goal) <= 3.0, "Glide landed away from goal at ${path.landing}")
    }
}
