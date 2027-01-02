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

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.math.copy
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.world.Input
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.ServerGameTest
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.RedStoneOreBlock
import net.minecraft.world.phys.Vec3
import java.util.function.Consumer

private const val TOLERANCE = 1.0E-9

private const val ARM_TIMEOUT_TICKS = 200
private const val ORE_WALK_TICKS = 40

/**
 * [SimulatedPlayer] has to predict where vanilla moves the player, tick for tick.
 *
 * Every scenario builds a lane, holds a set of keys and compares the predicted positions with the ones the player
 * went through. A simulation is made both before the player's tick and during it, where navigation makes its own.
 *
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L60-L70)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal val playerSimulation: GameTestScope.() -> Unit = {
    run("gamemode survival $playerName")
    run("attribute $playerName minecraft:fall_damage_multiplier base set 0")
    try {
        awaitClient("the player on the ground", SETTLE_TIMEOUT_TICKS) { it.player?.onGround() == true }

        val ground = origin.y
        val failures = try {
            scenarios.flatMap { scenario -> play(scenario, ground) }
        } finally {
            context.onClient { Recorder.stop() }
        }

        check(failures.isEmpty()) { "simulated movement differs:\n" + failures.joinToString("\n") }
        assertLevelStaysUntouched(ground)
    } finally {
        run("attribute $playerName minecraft:fall_damage_multiplier base reset")
    }
}

/**
 * @agent claude-opus-5-5
 */
public class PlayerSimulationGameTest : ServerGameTest(playerSimulation)

/**
 * Redstone ore lights up under whoever walks over it, on the client as well.
 *
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L75-L97)
 *
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
private fun GameTestScope.assertLevelStaysUntouched(ground: Int) {
    val lane = Lane(this, ground)
    run("tp $playerName ${LANE_START - 6}.5 $ground $LANE_Z.5 -90 0")
    ticks(10)
    lane.fill(
        fromX = LANE_START - 2,
        fromHeight = 0,
        toX = LANE_END,
        toHeight = LANE_HEIGHT,
        block = "air",
        halfWidth = 3,
    )
    lane.floor(LANE_START, 20)
    lane.floor(21, LANE_END, "redstone_ore")
    run("tp $playerName 18.5 ${ground + 1} $LANE_Z.5 -90 0")
    ticks(10)

    val (reached, lit) = client { client ->
        val keys = Input.EMPTY.copy(forward = true, sprint = true)
        val simulation = SimulatedPlayer.fromPlayer(checkNotNull(client.player), SimulatedInput(keys), false)
        repeat(ORE_WALK_TICKS) { simulation.tick() }

        val level = checkNotNull(client.level)
        simulation.blockX to (21..LANE_END).count { x ->
            level.getBlockState(BlockPos(x, ground, LANE_Z)).getValue(RedStoneOreBlock.LIT)
        }
    }

    check(reached > 21) { "the simulation only walked to x=$reached and never stepped on the ore" }
    check(lit == 0) { "a simulation walking over redstone ore lit $lit blocks of it" }
}

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L99-L128)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun GameTestScope.play(scenario: Scenario, ground: Int): List<String> {
    val lane = Lane(this, ground)
    run("tp $playerName ${LANE_START - 6}.5 $ground $LANE_Z.5 -90 0")
    lane.fill(
        fromX = LANE_START - 2,
        fromHeight = 0,
        toX = LANE_END,
        toHeight = LANE_HEIGHT,
        block = "air",
        halfWidth = 3,
    )
    scenario.build(lane)
    ticks(scenario.buildTicks)

    val recording = try {
        val (x, height) = scenario.start
        run("tp $playerName $x ${ground + height} $LANE_Z.5 -90 ${scenario.xRot}")
        ticks(scenario.settleTicks)
        scenario.prepare(this)

        client { client ->
            scenario.keys.forEach { key -> key.mapping(client).isDown = true }
            Recorder.start(scenario)
        }
        try {
            awaitClient(scenario.name, ARM_TIMEOUT_TICKS + scenario.ticks) { Recorder.recording?.isComplete == true }
            checkNotNull(Recorder.recording)
        } finally {
            client { client ->
                Key.entries.forEach { key -> key.mapping(client).isDown = false }
                Recorder.stop()
            }
        }
    } finally {
        scenario.cleanUp(this)
    }

    return recording.failures()
}

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L192-L194)
 *
 * @agent claude-fable-5-2
 */
private data class Step(val pos: Vec3, val onGround: Boolean) {
    constructor(player: Player) : this(player.position(), player.onGround())
}

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L196-L228)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 */
private class Recording(val scenario: Scenario) {
    var beforeTick: List<Step>? = null
    var duringTick: List<Step>? = null

    val steps = ArrayList<Step>()

    val isComplete get() = steps.size >= scenario.ticks

    fun predict(player: LocalPlayer, continuesTick: Boolean): List<Step> {
        val simulation = SimulatedPlayer.fromPlayer(player, scenario.input(), continuesTick)
        return List(scenario.ticks) {
            simulation.tick()
            Step(simulation)
        }
    }

    fun failures(): List<String> = listOfNotNull(
        difference("before the tick", checkNotNull(beforeTick)),
        difference("during the tick", checkNotNull(duringTick)),
    ).map { "${scenario.name}, $it" }

    private fun difference(made: String, predicted: List<Step>): String? {
        val tick = steps.indices.firstOrNull { tick ->
            val real = steps[tick]
            val simulated = predicted[tick]
            real.onGround != simulated.onGround || real.pos.distanceTo(simulated.pos) > TOLERANCE
        } ?: return null

        return "simulation made $made: tick $tick is ${predicted[tick]}, the player was ${steps[tick]}"
    }
}

/**
 * Predicts at the start of the client tick and right after the input read the keys, then records where the player
 * went at the end of each of its ticks. Only on the client thread.
 *
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L245-L398)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 */
private object Recorder {
    private var pending: Scenario? = null

    @Volatile
    var recording: Recording? = null
        private set

    private val tickHandler = Runnable {
        val scenario = pending ?: return@Runnable
        val player = Minecraft.getInstance().player ?: return@Runnable
        if (!scenario.armWhen(player)) {
            return@Runnable
        }

        pending = null
        recording = Recording(scenario).apply { beforeTick = predict(player, continuesTick = false) }
    }

    private val inputHandler = Consumer<LocalPlayer> { player ->
        val recording = recording?.takeIf { it.duringTick == null } ?: return@Consumer
        recording.duringTick = recording.predict(player, continuesTick = true)
    }

    private val postTickHandler = Consumer<LocalPlayer> { player ->
        val recording = recording?.takeIf { it.duringTick != null && !it.isComplete } ?: return@Consumer
        recording.steps += Step(player)
    }

    fun start(scenario: Scenario) {
        pending = scenario
        recording = null
        GameTicks.clientTick.addIfAbsent(tickHandler)
        GameTicks.afterInput.addIfAbsent(inputHandler)
        GameTicks.afterPlayerTick.addIfAbsent(postTickHandler)
    }

    fun stop() {
        pending = null
        recording = null
        GameTicks.clientTick.remove(tickHandler)
        GameTicks.afterInput.remove(inputHandler)
        GameTicks.afterPlayerTick.remove(postTickHandler)
    }
}
