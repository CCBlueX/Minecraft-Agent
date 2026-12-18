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
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.minecraft.world.entity.Pose
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * High-fidelity ~142-block reconstruction of MoveMC `Forest 13` (WR 21.15s = 423 ticks, TAS 19.40s = 388 ticks):
 * terraced hillside step-ups, tree trunks, two 2-block headhitter canopies, meadow dip, ravine gap, and cliff finish.
 *
 * Benchmarks `Minecraft-Agent`'s autonomous pathfinding + walking speed against the human WR and TAS times.
 *
 * @agent gemini-4-neon
 */
internal class MoveMcForest13BenchmarkTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 900
        private const val WR_TICKS = 423   // 21.15s
        private const val TAS_TICKS = 388  // 19.40s
        private val LIMITS = Limits(maxLength = 220.0, maxVisitedNodes = 200_000, maxComputeNanos = Long.MAX_VALUE)

        /**
         * Builds the ~142-block MoveMC `Forest 13` course from (0, 10, 0) to (142, 15, 0).
         */
        fun buildForest13(): Pair<TestWorld, BlockPos> {
            val world = TestWorld()

            // Section 1 (x = 0..22): Start ledge y=10, terraced hillside step-ups to y=12, tree trunk, drop to y=11.
            world.fill(-2, 9, -2, 6, 9, 2)
            world.fill(7, 10, -2, 12, 10, 2)
            world.fill(13, 11, -2, 18, 11, 2)
            world.fill(11, 11, 0, 11, 14, 0) // oak trunk to weave around
            world.fill(19, 10, -2, 24, 10, 2) // 1-block drop onto meadow approach

            // Section 2 (x = 25..46): Canopy 1 — 2-block headhitter ceiling (feet y=11, ceiling y=13) for 12 blocks.
            world.fill(25, 10, -2, 46, 10, 2)
            world.fill(26, 13, -1, 38, 13, 2) // low 2-block canopy on z=-1..2
            world.fill(25, 11, -2, 25, 14, -2) // tree trunk on left edge

            // Section 3 (x = 47..72): Meadow run with trunks, 1-block dip, and mini-headhitter overhang.
            world.fill(47, 10, -2, 54, 10, 2)
            world.fill(51, 11, 0, 51, 14, 0) // birch trunk
            world.fill(55, 9, -2, 59, 9, 2)  // 1-block dip
            world.fill(60, 10, -2, 72, 10, 2)
            world.fill(63, 13, -1, 69, 13, 1) // 6-block low overhang (headhitter)

            // Section 4 (x = 73..98): Steep hillside climb y=11 -> 12 -> 13 -> 14 with a 2-block ravine gap.
            world.fill(73, 11, -2, 78, 11, 2)
            world.fill(79, 12, -2, 83, 12, 2)
            // 2-block gap at x=84..85
            world.fill(86, 12, -2, 91, 12, 2)
            world.fill(92, 13, -2, 98, 13, 2)

            // Section 5 (x = 99..120): Canopy 2 — 12-block 2-block headhitter canopy (feet y=14, ceiling y=16),
            // then step down to cliffside ledges (y=13 -> y=12).
            world.fill(99, 13, -2, 112, 13, 2)
            world.fill(100, 16, -2, 111, 16, 1) // low 2-block canopy
            world.fill(104, 14, 2, 104, 16, 2)  // trunk beside corridor
            world.fill(113, 12, -2, 116, 12, 2) // 1-block drop
            world.fill(117, 11, -2, 120, 11, 2) // 1-block drop

            // Section 6 (x = 121..144): Cliffside ledges climbing y=12 -> 13 -> 14 -> 15 with a 2-block gap to finish.
            world.fill(121, 12, -1, 125, 12, 1)
            // 2-block gap at x=126..127
            world.fill(128, 12, -1, 131, 12, 1)
            world.fill(132, 13, -1, 136, 13, 1)
            world.fill(137, 14, -1, 144, 14, 1)

            return world to BlockPos(142, 15, 0)
        }
    }

    @Test
    fun `completes reconstructed MoveMC Forest 13 parkour at WR pace or faster`() {
        val (world, goal) = buildForest13()
        val start = Vec3(0.5, 10.0, 0.5)
        val abilities: WalkAbilities = walkAbilities(canParkour = true, riskyJumps = true)
        val search = RouteSearch(world.terrain(), start, BlockDestination(listOf(goal)), abilities, LIMITS)
        val path = completePath(search.advanceToEnd())

        val player = TestLevel(world).player(start, -90f)
        val motion = PlayerMotion(world.terrain(), MotionTraits.DEFAULT).apply {
            reset(start, PlayerMotion.RESTING, onGround = true)
        }
        val body = TestBody(player)
        val context = body.context()
        val follower = Follower(context, BlockActions(context))
        follower.follow(path, 0)

        var sprintLostTicks = 0
        var jumpTicks = 0
        var groundNoJumpTicks = 0
        var finishedAt = -1
        val exportPath = System.getenv("FOREST13_EXPORT") ?: System.getProperty("forest13.export")
        val traceLines = if (exportPath != null) ArrayList<String>(450) else null
        val splits = intArrayOf(25, 47, 73, 99, 121, 142)
        val splitTicks = IntArray(splits.size) { -1 }
        var nextSplit = 0

        for (tick in 0 until MAX_TICKS) {
            val keys = MovementKeys()
            val state = follower.tick(keys, player.yRot)
            if (state == FollowState.FINISHED) {
                finishedAt = tick
                break
            }
            assertTrue(state != FollowState.STUCK, "Stuck at tick $tick pos=${player.position().toAgent()}")

            val input = keys.directionalInput
            val forward = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
            val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
            val wasSprinting = motion.isSprinting
            if (motion.onGround && !keys.jump) groundNoJumpTicks++
            motion.tick(player.yRot, forward, strafe, keys.jump, follower.sprint, keys.sneak)
            if (wasSprinting && !motion.isSprinting) {
                sprintLostTicks++
            }
            if (keys.jump) jumpTicks++

            player.setPos(motion.position.toMinecraft())
            player.deltaMovement = motion.deltaMovement.toMinecraft()
            player.setOnGround(motion.onGround)
            player.horizontalCollision = motion.horizontalCollision
            player.isSprinting = motion.isSprinting
            player.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
            player.tickCount++
            while (nextSplit < splits.size && motion.x >= splits[nextSplit]) {
                splitTicks[nextSplit++] = tick
            }

            val target = follower.target
            val airStrafe = follower.wantsAirStrafe
            if (target != null && target.horizontalDistanceTo(motion.position) > 0.75) {
                val baseYRot = target.subtract(motion.position).yRot
                val wanted = if (airStrafe) Mth.wrapDegrees(baseYRot + 45f) else baseYRot
                player.yRot += Mth.wrapDegrees(wanted - player.yRot)
            }
            if (traceLines != null) {
                traceLines += buildString {
                    append(tick).append(',')
                    append("%.4f".format(motion.x)).append(',')
                    append("%.4f".format(motion.y)).append(',')
                    append("%.4f".format(motion.z)).append(',')
                    append("%.4f".format(motion.deltaX)).append(',')
                    append("%.4f".format(motion.deltaY)).append(',')
                    append("%.4f".format(motion.deltaZ)).append(',')
                    append("%.3f".format(player.yRot)).append(',')
                    append(if (motion.onGround) 1 else 0).append(',')
                    append(if (motion.isSprinting) 1 else 0).append(',')
                    append(forward).append(',')
                    append(strafe).append(',')
                    append(if (keys.jump) 1 else 0).append(',')
                    append(if (airStrafe) 1 else 0)
                }
            }
            assertTrue(player.y > 5.0, "Fell off course at tick $tick pos=${motion.position}")
        }

        if (exportPath != null && traceLines != null) {
            val outFile = File(exportPath)
            outFile.parentFile?.mkdirs()
            val header = "tick,x,y,z,vx,vy,vz,yRot,onGround,sprinting,forward,strafe,jump,airStrafe"
            outFile.writeText(header + "\n" + traceLines.joinToString("\n") + "\n")
        }

        assertTrue(finishedAt > 0, "Did not finish within $MAX_TICKS ticks, ended at ${motion.position}")
        val seconds = finishedAt / 20.0
        val avgSpeed = 142.0 / seconds
        var prevX = 0
        var prevT = 0
        for (i in splits.indices) {
            val t = if (splitTicks[i] >= 0) splitTicks[i] else finishedAt
            val dt = (t - prevT).coerceAtLeast(1)
            val dx = splits[i] - prevX
            println("  Section ${i + 1} (x=$prevX..${splits[i]}): ${dt}t (${"%.2f".format(dx / (dt / 20.0))} b/s)")
            prevX = splits[i]
            prevT = t
        }
        println(
            "Forest 13 benchmark: $finishedAt ticks (${"%.2f".format(seconds)}s, ${"%.2f".format(avgSpeed)} b/s) | " +
                "WR=${WR_TICKS}t (21.15s), TAS=${TAS_TICKS}t (19.40s) | jumps=$jumpTicks, groundNoJump=$groundNoJumpTicks, sprintLost=$sprintLostTicks",
        )
        assertTrue(
            finishedAt <= WR_TICKS,
            "Expected WR pace (<= $WR_TICKS ticks / 21.15s), took $finishedAt ticks (${"%.2f".format(seconds)}s, " +
                "jumps=$jumpTicks, sprintLost=$sprintLostTicks)",
        )
    }
}
