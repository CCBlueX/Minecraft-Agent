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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.Random
import kotlin.io.path.Path
import kotlin.test.assertNotNull

/**
 * How many of [SHOTS] arrows with the spread of the game hit a player who presses keys by a seeded script, each after
 * the [AimControl] watched it for [WATCHED] ticks. Every arrow is let go as soon as the bow is drawn.
 *
 * @agent claude-opus-5-6
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HitRateTest {

    private companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        const val SHOTS = 200
        const val WATCHED = 40
        const val DRAWN = 20
        const val SPREAD = 0.0172275
        val DISTANCES = listOf(15, 30, 50)
        val OPEN: TestWorld = TestWorld().fill(-45, 0, -45, 45, 0, 95)
    }

    /**
     * What the target does, and how many percent of the arrows have to hit it at each of [DISTANCES].
     */
    enum class Doing(internal vararg val leastHits: Int) {
        RUNS(90, 75, 50),
        STRAFES(30, 15, 5),
        JUMPS(85, 45, 20),
        BRIDGES(95, 95, 85),
    }

    private class Script(
        private val doing: Doing,
        private val random: Random,
        private val simulation: SimulatedPlayer,
    ) {
        private var side = if (random.nextBoolean()) 90f else -90f
        private var turn = 0f
        private val phase = random.nextInt(10)

        fun press(tick: Int) {
            val view = ViewRotation.fromVector(simulation.position().toAgent().reverse())
            val isTurning = random.nextInt(if (doing == Doing.STRAFES) 12 else 40) == 0
            if (isTurning) side = -side
            when (doing) {
                Doing.RUNS -> {
                    if (random.nextInt(20) == 0) turn = random.nextFloat(-3f, 3f)
                    simulation.yRot = if (tick == 0) side + random.nextFloat(-40f, 40f) else simulation.yRot + turn
                    press(Input(true, false, false, false, false, false, true))
                }
                Doing.STRAFES -> {
                    simulation.yRot = view.yRot
                    press(Input(false, false, side > 0, side < 0, false, false, false))
                }
                Doing.JUMPS -> {
                    simulation.yRot = view.yRot + side
                    press(Input(true, false, false, false, true, false, true))
                }
                Doing.BRIDGES -> {
                    simulation.yRot = 90f
                    simulation.xRot = 78f
                    press(Input(false, true, false, false, false, (tick + phase) % 10 < 6, false))
                }
            }
        }

        private fun press(keys: Input) {
            simulation.input = SimulatedInput(keys)
        }
    }

    private fun isHit(doing: Doing, distance: Int, random: Random, isNative: Boolean): Boolean {
        val world = if (doing == Doing.BRIDGES) TestWorld().fill(-40, 0, distance, 40, 0, distance) else OPEN
        val level = TestLevel(world)
        val shooter = level.player(TestWorld.feet(0, 1, 0))
        val player = level.player(TestWorld.feet(0, 1, distance))
        val target = player.toAgent()
        val simulation = SimulatedPlayer.fromPlayer(player, SimulatedInput(Input.EMPTY), continuesTick = false)
        val script = Script(doing, random, simulation)
        val body = TestAgentBody(shooter)
        if (isNative) level.toAgent().copyAtOnce()
        val aimControl = AimControl(if (isNative) body else KotlinBody(body))
        fun move(tick: Int) {
            script.press(tick)
            simulation.tick()
            player.setOldPosAndRot()
            player.setPos(simulation.position())
            player.yRot = simulation.yRot
            player.xRot = simulation.xRot
            player.setOnGround(simulation.onGround())
            player.isSprinting = simulation.isSprinting
            player.isShiftKeyDown = simulation.input.keys.shift
        }
        var rotation = ViewRotation.ZERO
        repeat(WATCHED) { tick ->
            move(tick)
            aimControl.tick(listOf(shooter.toAgent(), target))
            if (tick >= WATCHED - DRAWN) {
                rotation = assertNotNull(aimControl.aimAt(target, DRAWN, Clearance.ANY)).rotation
            }
        }
        move(WATCHED)
        val spread = List(3) { SPREAD * (random.nextDouble() - random.nextDouble()) }
        val way = rotation.viewVector.add(spread[0], spread[1], spread[2])
        val start = shooter.toAgent().eyePosition.subtract(0.0, 0.1, 0.0)
        val arrow = SimulatedArrow(level.toAgent(), start, way.scale(3.0), collideEntities = false)
        for (tick in 1..WATCHED) {
            move(WATCHED + tick)
            val from = arrow.pos
            val isOver = arrow.tick() != null
            val margin = ((tick - 2) / 20.0).coerceIn(0.0, 0.3)
            if (target.boundingBox.inflate(margin).clip(from, arrow.pos) != null) return true
            if (isOver) return false
        }
        return false
    }

    private fun measure(doing: Doing, isNative: Boolean) {
        val hits = DISTANCES.map { distance ->
            val random = Random(distance.toLong())
            100 * (1..SHOTS).count { isHit(doing, distance, random, isNative) } / SHOTS
        }
        val by = if (isNative) "natively" else "in Kotlin"
        println("$doing at $DISTANCES blocks: $hits % of $SHOTS arrows each, aimed $by")
        assertTrue(hits.indices.all { hits[it] >= doing.leastHits[it] }, "$hits % hit")
    }

    @ParameterizedTest
    @EnumSource
    fun `arrows hit who`(doing: Doing) = measure(doing, isNative = false)

    @ParameterizedTest
    @EnumSource
    fun `arrows aimed by the library hit who`(doing: Doing) {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        measure(doing, isNative = true)
    }
}
