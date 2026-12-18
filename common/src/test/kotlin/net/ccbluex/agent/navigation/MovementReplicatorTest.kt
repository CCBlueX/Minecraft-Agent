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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toMinecraft
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Replicates the real video-mapped MoveMC `Forest 13` WR movement trace (`movemc_forest13_movement.csv`)
 * tick by tick through [MovementReplicator] and [PlayerMotion].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal class MovementReplicatorTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `replicates the mapped MoveMC Forest 13 WR run through Body and PlayerMotion`() {
        val stream = checkNotNull(javaClass.getResourceAsStream("/movemc_forest13_movement.csv"))
        val fullTrace = MovementTrace.parseCsv(stream.bufferedReader().readLines())
        // The 21.15s WR run spans ticks 100..523 (t = 5.00s .. 26.15s) after the attempt reset.
        val wrRun = fullTrace.slice(100, 523)
        assertEquals(424, wrRun.steps.size)

        val world = TestWorld.flat()
        val start = Vec3(0.5, 1.0, 0.5)
        val player = TestLevel(world).player(start, 0f)
        val body = TestBody(player)
        val motion = PlayerMotion(world.terrain(), MotionTraits.DEFAULT).apply {
            reset(start, PlayerMotion.RESTING, onGround = true)
        }
        val replicator = MovementReplicator(wrRun, Turning.humanPaced(Turning.instant()))

        var totalDistance = 0.0
        var prevX = motion.x
        var prevZ = motion.z
        var simulatedJumps = 0
        var ticks = 0

        while (replicator.tick(body)) {
            val jumped = stepSimulation(player, body, motion)
            if (jumped) {
                simulatedJumps++
            }
            totalDistance += hypot(motion.x - prevX, motion.z - prevZ)
            prevX = motion.x
            prevZ = motion.z
            ticks++
        }

        val expectedYaw = wrRun.steps.sumOf { it.yawDelta.toDouble() }.toFloat()
        val avgSpeed = totalDistance / (ticks / 20.0)

        assertTrue(replicator.isFinished)
        assertEquals(wrRun.steps.size, ticks)
        assertTrue(replicator.executedJumps >= 20, "Expected >= 20 jumps, got ${replicator.executedJumps}")
        assertTrue(
            replicator.executedHeadhitters >= 5,
            "Expected >= 5 headhitters, got ${replicator.executedHeadhitters}",
        )
        assertTrue(simulatedJumps >= 10, "Expected >= 10 physics jumps executed, got $simulatedJumps")
        assertTrue(abs(player.yRot - expectedYaw) < 0.5f, "Yaw drift: got ${player.yRot}, expected $expectedYaw")
        assertTrue(avgSpeed > 4.5, "Expected fast run (> 4.5 b/s), got $avgSpeed b/s over $totalDistance blocks")
    }

    private fun stepSimulation(
        player: net.minecraft.world.entity.player.Player,
        body: TestBody,
        motion: PlayerMotion,
    ): Boolean {
        val look = body.looked
        if (look != null) {
            player.yRot = look.yRot
            player.xRot = look.xRot
        }
        val input = body.pressed
        val forward = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
        val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
        val wasOnGround = motion.onGround
        motion.tick(player.yRot, forward, strafe, input.jump, input.sprint, input.shift)
        player.setPos(motion.position.toMinecraft())
        player.deltaMovement = motion.deltaMovement.toMinecraft()
        player.setOnGround(motion.onGround)
        player.isSprinting = motion.isSprinting
        player.tickCount++
        return wasOnGround && input.jump && !motion.onGround
    }
}
