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

package net.ccbluex.agent.navigation.walk

import it.unimi.dsi.fastutil.longs.LongSets
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies staged long-distance route planning across wide water crossings, steep terrain climbs, and widened
 * detours under default options.
 *
 * @agent gemini-4-neon
 */
internal class PlanningTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val snapshots = ArrayList<IntRange>()

    private fun setupPlanning(
        world: TestWorld,
        start: Vec3,
        inWater: Boolean = false,
        options: Options = Options(canParkour = false),
    ): Triple<Planning, Follower, net.minecraft.world.entity.player.Player> {
        val level = TestLevel(world)
        val mcPlayer = level.player(start, -90f).apply {
            setOnGround(!inWater)
            foodData.foodLevel = 20
        }
        val base = TestBody(mcPlayer)
        val agentPlayer = if (inWater) {
            object : Player by base.player {
                override val isInWater: Boolean = true
            }
        } else {
            base.player
        }
        val body = object : Body by base {
            override val player: Player = agentPlayer
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks {
                    snapshots += minY..maxY
                    return object : LevelBlocks by world {
                        override fun isKnown(x: Int, y: Int, z: Int): Boolean =
                            world.isKnown(x, y, z) && x in minX..maxX && y in minY..maxY && z in minZ..maxZ
                    }
                }
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { options },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("Test"),
        )
        val follower = Follower(context, BlockActions(context))
        val planning = Planning(context, follower, LongSets.emptySet())
        return Triple(planning, follower, mcPlayer)
    }

    private fun awaitRoute(planning: Planning, follower: Follower, goal: Vec3, position: Vec3, ticks: Int = 200) {
        repeat(ticks) {
            planning.tick(goal)
            planning.collect(position)
            if (follower.path != null) return
            planning.planIfNeeded(NearDestination(goal, 1.5), goal, position)
            Thread.sleep(2)
        }
    }

    @Test
    fun `planIfNeeded requests the next stage while swimming near a stage end`() {
        val world = TestWorld()
            .fill(-4, 60, -4, 90, 60, 4, TestWorld.STONE)
            .fill(0, 61, -4, 84, 63, 4, Blocks.WATER.defaultBlockState())
            .fill(-4, 63, -4, -1, 63, 4, TestWorld.STONE)
            .fill(85, 63, -4, 90, 63, 4, TestWorld.STONE)
        val start = Vec3(2.5, 63.2, 0.5)
        val goal = Vec3(88.5, 64.0, 0.5)
        val (planning, follower, mcPlayer) = setupPlanning(world, start, inWater = true)

        awaitRoute(planning, follower, goal, start)
        val firstPath = assertNotNull(follower.path, "Expected initial swim stage path")

        // Advance along the path near the stage end while still swimming (onGround = false, isInWater = true)
        val nearIndex = (firstPath.steps.size - 4).coerceAtLeast(0)
        val nearEnd = firstPath.steps[nearIndex].feet
        mcPlayer.setPos(nearEnd.x, nearEnd.y, nearEnd.z)
        mcPlayer.setOnGround(false)
        follower.follow(firstPath, nearIndex)
        repeat(6) { planning.tick(goal) }
        planning.planIfNeeded(NearDestination(goal, 1.5), goal, nearEnd)

        assertTrue(planning.isSearching, "Expected next stage search to start while swimming near stage end")
    }

    @Test
    fun `staged route search snapshots steep terrain climbs beyond 16 vertical blocks`() {
        val world = TestWorld()
        // Smooth 1-block-per-step staircase climbing 30 blocks vertically across x=0..30, then flat to x=120
        world.fill(-4, 63, -4, 0, 63, 4, TestWorld.STONE)
        for (x in 1..30) {
            world.fill(x, 63 + x - 1, -4, x, 63 + x, 4, TestWorld.STONE)
        }
        world.fill(31, 93, -4, 125, 93, 4, TestWorld.STONE)
        val start = Vec3(0.5, 64.0, 0.5)
        val goal = Vec3(120.5, 94.0, 0.5)
        val (planning, follower, _) = setupPlanning(world, start)

        awaitRoute(planning, follower, goal, start)
        val path = assertNotNull(follower.path, "Expected staged path climbing steep ridge")
        val maxY = path.steps.maxOf { it.to.y }
        assertTrue(maxY >= 88, "Expected staged route to climb past start.y+24 (y>=88), got maxY=$maxY")
    }

    @Test
    fun `widened search with default options scales node budget to escape a wide canyon`() {
        // Wide U-canyon: front wall at x=20 (z=-42..42), side walls back to x=-18.
        // Standing at the front wall (x=19.5), backtracking west then around z=+-43 requires > 8,000 nodes
        // so widening must scale maxVisitedNodes on default options.
        val world = TestWorld().fill(-30, 63, -58, 110, 63, 58, TestWorld.STONE)
        world.fill(20, 64, -42, 22, 68, 42, TestWorld.STONE)
        world.fill(-18, 64, -42, 20, 68, -40, TestWorld.STONE)
        world.fill(-18, 64, 40, 20, 68, 42, TestWorld.STONE)
        val start = Vec3(19.5, 64.0, 0.5)
        val goal = Vec3(100.5, 64.0, 0.5)
        val (planning, follower, _) = setupPlanning(world, start, options = Options(canParkour = false))

        // Allow up to 2 failures + widening so scaled search escapes the canyon
        var escaped = false
        for (tick in 0 until 200) {
            planning.tick(goal)
            planning.collect(start)
            val path = follower.path
            if (path != null && (path.end.x > 22.0 || abs(path.end.z) > 42.0)) {
                escaped = true
                break
            }
            planning.planIfNeeded(NearDestination(goal, 1.5), goal, start)
            Thread.sleep(5)
        }
        assertTrue(escaped, "Expected widened default search to escape deep U-canyon past wall/opening")
    }

    @Test
    fun `collect defers replacing the active route while mid-air on a parkour jump`() {
        val world = TestWorld()
            .fill(-2, 63, -2, 0, 63, 2, TestWorld.STONE)
            .fill(3, 63, -2, 6, 63, 2, TestWorld.STONE)
            .fill(9, 63, -2, 95, 63, 2, TestWorld.STONE)
        val start = Vec3(-1.5, 64.0, 0.5)
        val goal = Vec3(92.5, 64.0, 0.5)
        val (planning, follower, mcPlayer) = setupPlanning(
            world,
            start,
            options = Options(canParkour = true, riskyJumps = true),
        )

        awaitRoute(planning, follower, goal, start)
        val initial = assertNotNull(follower.path, "Expected initial parkour stage route")
        val jumpIndex = initial.steps.indexOfFirst { it.jump != null }
        assertTrue(jumpIndex >= 0, "Expected parkour jump step in initial route")
        val jumpStep = initial.steps[jumpIndex]

        val takeoff = Vec3.atBottomCenterOf(jumpStep.from)
        mcPlayer.setPos(takeoff.x, takeoff.y, takeoff.z)
        mcPlayer.setOnGround(true)
        follower.follow(initial, jumpIndex)
        repeat(6) { planning.tick(goal) }
        val shiftedGoal = Vec3(95.0, 64.0, 0.5)
        planning.planIfNeeded(NearDestination(shiftedGoal, 1.5), shiftedGoal, takeoff)
        assertTrue(planning.isSearching, "Expected background replan to start")

        val midAir = takeoff.lerp(jumpStep.feet, 0.25).add(0.0, 0.4, 0.0)
        mcPlayer.setPos(midAir.x, midAir.y, midAir.z)
        mcPlayer.setOnGround(false)
        repeat(40) {
            planning.tick(shiftedGoal)
            planning.collect(midAir)
            Thread.sleep(2)
        }
        assertTrue(follower.path === initial, "Expected mid-air parkour route to stay intact until landing")

        mcPlayer.setPos(jumpStep.feet.x, jumpStep.feet.y, jumpStep.feet.z)
        mcPlayer.setOnGround(true)
        repeat(40) {
            planning.tick(shiftedGoal)
            planning.collect(jumpStep.feet)
            if (follower.path !== initial) return@repeat
            Thread.sleep(2)
        }
        assertTrue(follower.path !== initial, "Expected deferred replacement route to be accepted on landing")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a short walk snapshots 16 blocks up and down and widens once it found nothing`() {
        val world = TestWorld().fill(-4, 63, -4, 0, 63, 4, TestWorld.STONE)
        val start = Vec3(0.5, 64.0, 0.5)
        val goal = Vec3(20.5, 64.0, 0.5)
        val (planning, _, _) = setupPlanning(world, start)

        for (tick in 0 until 200) {
            planning.tick(goal)
            planning.collect(start)
            planning.planIfNeeded(NearDestination(goal, 1.5), goal, start)
            if (snapshots.any { it.last >= 64 + 32 }) break
            Thread.sleep(2)
        }

        assertTrue(snapshots.first().last in 64 + 16..64 + 20, "Expected a margin of 16, got ${snapshots.first()}")
        assertTrue(snapshots.last().last >= 64 + 32, "Expected a wider snapshot after a failure, got $snapshots")
    }
}
