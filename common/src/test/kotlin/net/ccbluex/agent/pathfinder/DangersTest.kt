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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.STONE
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.simulation.ElytraMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.math.ceil
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No way through the air touches a block that hurts or one that is unknown.
 *
 * @agent claude-opus-5-6
 */
class DangersTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val WIDTH = 48
        private const val HEIGHT = 32
        private const val LANDS_AT = 4.0
        private val LIMITS = Limits(128.0, maxVisitedNodes = 4_000, maxComputeNanos = Long.MAX_VALUE)
        private val HARMFUL = listOf(Blocks.FIRE, Blocks.LAVA, Blocks.MAGMA_BLOCK, Blocks.COBWEB)
            .map { it.defaultBlockState().toAgent() }
    }

    private fun box(feet: Vec3, height: Double) =
        AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + height, feet.z + 0.3)

    private fun cells(box: AABB): Sequence<BlockPos> = sequence {
        for (x in Mth.floor(box.minX + 1.0E-6)..Mth.floor(box.maxX - 1.0E-6)) {
            for (y in Mth.floor(box.minY + 1.0E-6)..Mth.floor(box.maxY - 1.0E-6)) {
                for (z in Mth.floor(box.minZ + 1.0E-6)..Mth.floor(box.maxZ - 1.0E-6)) yield(BlockPos(x, y, z))
            }
        }
    }

    private fun TestWorld.harmIn(box: AABB): BlockPos? =
        cells(box).firstOrNull { !isKnown(it.x, it.y, it.z) || getBlockState(it) in HARMFUL }

    private fun dangers(random: Random): TestWorld {
        val world = TestWorld { x, z -> x in 0 until WIDTH && z in 0 until WIDTH }
        world.set(-1, 0, -1, STONE).set(WIDTH, HEIGHT - 1, WIDTH, STONE)
        repeat(60) {
            val state = if (random.nextInt(3) == 0) STONE else HARMFUL.random(random)
            val (x, y, z) = List(3) { random.nextInt(WIDTH) }
            val (dx, dy, dz) = List(3) { random.nextInt(5) }
            val (toX, toZ) = minOf(x + dx, WIDTH - 1) to minOf(z + dz, WIDTH - 1)
            world.fill(x, y % HEIGHT, z, toX, minOf(y % HEIGHT + dy, HEIGHT - 1), toZ, state)
        }
        return world
    }

    private fun check(height: Double, search: (Random, TestWorld, Vec3, NearDestination) -> Search<Route>) {
        var count = 0
        for (seed in 0 until 6) {
            val random = Random(seed)
            val world = dangers(random)
            val spots = generateSequence {
                Vec3(random.nextInt(WIDTH) + 0.5, random.nextInt(HEIGHT).toDouble(), random.nextInt(WIDTH) + 0.5)
            }.filter { spot -> cells(box(spot, 1.8)).all { world.getBlockState(it) == AIR } }
                .filter { spot -> world.harmIn(box(spot, 1.8)) == null }
            for ((start, end) in spots.zipWithNext().take(20)) {
                val outcome = search(random, world, start, NearDestination(end, 1.0)).advanceToEnd()
                val route = (outcome as? Outcome.Found)?.value ?: continue
                count++
                route.points.zipWithNext { from, to ->
                    val way = to.subtract(from)
                    val samples = ceil(way.length() * 20.0).toInt().coerceAtLeast(1)
                    for (sample in 0..samples) {
                        val at = from.fma(sample.toDouble() / samples, way)
                        assertEquals(null, world.harmIn(box(at, height)), "$seed: at $at from $from to $to")
                    }
                }
            }
        }
        assertTrue(count > 40, "only $count routes")
    }

    @ParameterizedTest
    @EnumSource
    fun `flights touch nothing that hurts`(flyer: Flyer) = check(1.8) { _, world, start, goal ->
        flyer.flight(flyer.terrain(world), start, goal, FlyAbilities.creative(0.05f, isFlying = true), LIMITS)
    }

    @ParameterizedTest
    @EnumSource
    fun `airways touch nothing that hurts`(flyer: Flyer) = check(0.6) { random, world, start, goal ->
        flyer.airway(flyer.terrain(world), start, goal, random.nextInt(2).toDouble(), LIMITS)
    }

    /**
     * A tower to start from and a floor with blocks that hurt strewn in.
     */
    private fun landingPlace(random: Random): TestWorld {
        val world = TestWorld().fill(0, 0, 0, 110, 3, WIDTH)
        for (x in 50..100) {
            for (z in 8..40) {
                val state = HARMFUL.getOrNull(random.nextInt(40)) ?: continue
                world.set(x, if (state == HARMFUL[0]) 4 else 3, z, state)
            }
        }
        return world.fill(4, 4, 20, 8, 39, 28)
    }

    private fun TestWorld.hurts(feet: Vec3) = harmIn(box(feet, 0.6)) ?: harmIn(box(feet.add(0.0, -0.1, 0.0), 0.6))

    @ParameterizedTest
    @EnumSource
    fun `glides land on nothing that hurts`(flyer: Flyer) {
        val abilities = GlideAbilities(rockets = 0, rocketTicks = 0, glideTicks = 2_400)
        val landings = (0 until 60).mapNotNull { seed ->
            val world = landingPlace(Random(seed))
            val goal = Vec3(60.5 + seed % 30, LANDS_AT, 24.5)
            val search = flyer.glide(flyer.terrain(world), Vec3(6.5, 40.0, 24.5), goal, 3.0, abilities)
            (search.advanceToEnd() as? Outcome.Found)?.let { world.hurts(it.value.landing) to seed }
        }
        assertTrue(landings.size > 3, "only ${landings.size} landings")
        assertEquals(emptyList(), landings.filter { it.first != null })
    }

    @ParameterizedTest
    @EnumSource
    fun `passages touch down on nothing that hurts`(flyer: Flyer) {
        var landed = 0
        var hurt = 0
        for (seed in 0 until 40) {
            val world = landingPlace(Random(seed))
            val target = (70..100).map { Vec3(it + 0.5, LANDS_AT, 24.5) }.first { world.hurts(it) == null }
            val terrain = flyer.terrain(world)
            val passage = flyer.passage(terrain, target, clearance = 1.0, landsAtTarget = true)
            var position = Vec3(12.5, 44.0, 24.5)
            var motion = Vec3(1.0, 0.0, 0.0)
            passage.follow(Route(position, listOf(position, target), canReach = true))
            for (tick in 0 until 600) {
                val controls = passage.steer(position, motion)
                motion = ElytraMotion.updateFallFlyingMovement(motion, controls.yRot, controls.xRot, isBoosted = false)
                val swept = box(position, 0.6).expandTowards(motion)
                if (cells(swept).any { world.getBlockState(it) != AIR }) {
                    if (world.harmIn(swept) == null) landed++ else hurt++
                    break
                }
                position = position.add(motion)
            }
        }
        assertTrue(hurt * 10 <= landed, "$landed landed, $hurt on something that hurts")
    }
}
