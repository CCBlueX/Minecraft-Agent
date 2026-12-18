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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.FollowState
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.completePath
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Pose
import org.junit.jupiter.api.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlin.math.floor
import kotlin.test.assertTrue

/**
 * Benchmarks `Minecraft-Agent`'s autonomous pathfinding and walking on the real `Forest_13` map geometry
 * captured in `/forest_13_real_map.txt.gz` (454,134 blocks, 84 exact block states).
 *
 * @agent gemini-4-neon
 */
internal class MoveMcForest13BenchmarkTest {

    private data class LoadedMap(
        val world: TestWorld,
        val start: Vec3,
        val goal: Vec3,
    )

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 1000
        private val LIMITS = Limits(maxLength = 240.0, maxVisitedNodes = 250_000, maxComputeNanos = Long.MAX_VALUE)

        private fun loadRealForest13(): LoadedMap {
            val resource = MoveMcForest13BenchmarkTest::class.java
                .getResourceAsStream("/forest_13_real_map.txt.gz")
            val stream = checkNotNull(resource) { "Missing /forest_13_real_map.txt.gz test resource" }
            val world = TestWorld()
            var start = Vec3.ZERO
            var goal = Vec3.ZERO
            BufferedReader(InputStreamReader(GZIPInputStream(stream))).use { reader ->
                val mapLine = reader.readLine()
                check(mapLine.startsWith("MAP "))
                val startParts = reader.readLine().split(' ')
                start = Vec3(startParts[1].toDouble(), startParts[2].toDouble(), startParts[3].toDouble())
                val goalParts = reader.readLine().split(' ')
                goal = Vec3(goalParts[1].toDouble(), goalParts[2].toDouble(), goalParts[3].toDouble())
                reader.readLine() // WR / TAS header

                val paletteCount = reader.readLine().substringAfter(' ').toInt()
                val palette = Array<BlockState>(paletteCount) {
                    val spec = reader.readLine()
                    BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, spec, false).blockState.toAgent()
                }

                val runCount = reader.readLine().substringAfter(' ').toInt()
                repeat(runCount) {
                    val parts = reader.readLine().split(' ')
                    val x = parts[0].toInt()
                    val y = parts[1].toInt()
                    val z = parts[2].toInt()
                    val len = parts[3].toInt()
                    val idx = parts[4].toInt()
                    world.fill(x, y, z, x + len - 1, y, z, palette[idx])
                }
            }
            return LoadedMap(world, start, goal)
        }
    }

    @Test
    fun `completes real Forest 13 map`() {
        val loaded = loadRealForest13()
        val terrain = loaded.world.terrain()
        val floorGoal = snapGoalToFloor(terrain, loaded.goal)

        val abilities: WalkAbilities = walkAbilities(canParkour = true, riskyJumps = true, safeFall = 4)
        val search = RouteSearch(terrain, loaded.start, NearDestination(floorGoal, 1.85), abilities, LIMITS)
        val path = completePath(search.advanceToEnd())

        val player = TestLevel(loaded.world).player(loaded.start, loaded.goal.subtract(loaded.start).yRot)
        val motion = PlayerMotion(terrain, MotionTraits.DEFAULT).apply {
            reset(loaded.start, PlayerMotion.RESTING, onGround = true)
        }
        val context = TestBody(player).context()
        val follower = Follower(context, BlockActions(context)).apply { follow(path, 0) }

        val finishedAt = simulateRun(player, motion, follower, floorGoal)
        assertTrue(finishedAt > 0, "Did not finish real Forest 13 within $MAX_TICKS ticks, ended at ${motion.position}")
        val seconds = finishedAt / 20.0
        val speed = loaded.start.horizontalDistanceTo(loaded.goal) / seconds
        println("Real Forest 13 map: $finishedAt ticks (${"%.2f".format(seconds)}s, ${"%.2f".format(speed)} b/s)")
    }

    private fun snapGoalToFloor(terrain: net.ccbluex.agent.pathfinder.terrain.Terrain, goal: Vec3): Vec3 {
        val gx = floor(goal.x).toInt()
        val gz = floor(goal.z).toInt()
        var gy = floor(goal.y).toInt()
        while (gy > 50 && !terrain.isStandable(BlockPos(gx, gy, gz))) {
            gy--
        }
        return Vec3(goal.x, gy.toDouble(), goal.z)
    }

    private fun simulateRun(
        player: net.minecraft.world.entity.player.Player,
        motion: PlayerMotion,
        follower: Follower,
        floorGoal: Vec3,
    ): Int {
        for (tick in 0 until MAX_TICKS) {
            if (motion.position.distanceTo(floorGoal) <= 1.85) {
                return tick
            }
            val keys = MovementKeys()
            val state = follower.tick(keys, player.yRot)
            if (state == FollowState.FINISHED) {
                return tick
            }
            assertTrue(state != FollowState.STUCK, "Stuck at tick $tick pos=${player.position().toAgent()}")
            stepPlayer(player, motion, follower, keys)
        }
        return -1
    }

    private fun stepPlayer(
        player: net.minecraft.world.entity.player.Player,
        motion: PlayerMotion,
        follower: Follower,
        keys: MovementKeys,
    ) {
        val input = keys.directionalInput
        val forward = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
        val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
        motion.tick(player.yRot, forward, strafe, keys.jump, follower.sprint, keys.sneak)
        player.setPos(motion.position.toMinecraft())
        player.deltaMovement = motion.deltaMovement.toMinecraft()
        player.setOnGround(motion.onGround)
        player.horizontalCollision = motion.horizontalCollision
        player.isSprinting = motion.isSprinting
        player.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
        player.tickCount++
        val target = follower.target ?: return
        if (target.horizontalDistanceTo(motion.position) > 0.75) {
            val baseYRot = target.subtract(motion.position).yRot
            val wanted = if (follower.wantsAirStrafe) Mth.wrapDegrees(baseYRot + 45f) else baseYRot
            player.yRot += Mth.wrapDegrees(wanted - player.yRot)
        }
    }
}
