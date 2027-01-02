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
import net.ccbluex.agent.world.Input
import net.ccbluex.gametest.harness.GameTestScope
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import kotlin.math.abs

internal const val LANE_Z = 20
internal const val LANE_START = 16
internal const val LANE_END = 60
internal const val LANE_HEIGHT = 12
internal const val SETTLE_TIMEOUT_TICKS = 200

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L130-L154)
 *
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class Lane(private val scope: GameTestScope, private val ground: Int) {

    fun fill(fromX: Int, fromHeight: Int, toX: Int, toHeight: Int, block: String, halfWidth: Int = 1) {
        scope.run(
            "fill $fromX ${ground + fromHeight} ${LANE_Z - halfWidth} " +
                "$toX ${ground + toHeight} ${LANE_Z + halfWidth} $block",
        )
    }

    fun command(command: String) {
        scope.run(command)
    }

    fun floor(fromX: Int, toX: Int, block: String = "stone") =
        fill(fromX = fromX, fromHeight = 0, toX = toX, toHeight = 0, block = block)

    fun pool(fromX: Int, toX: Int, depth: Int) {
        fill(fromX = fromX - 1, fromHeight = 0, toX = toX + 1, toHeight = depth, block = "glass", halfWidth = 2)
        fill(fromX = fromX, fromHeight = 0, toX = toX, toHeight = depth, block = "water")
    }

    /**
     * Waits until the client knows every block placed so far: one placed after them comes after them.
     *
     * @agent claude-opus-5-6
     */
    fun awaitBlocks() {
        val last = BlockPos(LANE_START - 4, ground + LANE_HEIGHT + 2, LANE_Z)
        for (block in listOf("stone", "air")) {
            scope.run("setblock ${last.x} ${last.y} ${last.z} $block")
            scope.awaitClient("the lane", SETTLE_TIMEOUT_TICKS) { client ->
                checkNotNull(client.level).getBlockState(last).isAir == (block == "air")
            }
        }
    }

    /**
     * Puts the player at [x], [height] above the ground, and waits until it is there.
     *
     * @agent claude-opus-5-6
     */
    fun teleport(x: Double, height: Int, xRot: Float = 0f) {
        scope.run("tp ${scope.playerName} $x ${ground + height} $LANE_Z.5 -90 $xRot")
        scope.awaitClient("the player at $x", SETTLE_TIMEOUT_TICKS) { client ->
            abs(checkNotNull(client.player).x - x) < 0.5
        }
    }
}

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L157-L163)
 *
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal enum class Key(val mapping: (Minecraft) -> KeyMapping) {
    FORWARD({ it.options.keyUp }),
    LEFT({ it.options.keyLeft }),
    JUMP({ it.options.keyJump }),
    SNEAK({ it.options.keyShift }),
    SPRINT({ it.options.keySprint }),
}

/**
 * From LiquidBounce: [PlayerSimulationGameTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/gametest/kotlin/net/ccbluex/liquidbounce/gametest/PlayerSimulationGameTest.kt#L170-L189)
 *
 * @param start x and height above the ground the player is teleported to, looking down the lane
 * @param armWhen the tick the comparison starts at, with [keys] held since [prepare]
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class Scenario(
    val name: String,
    val keys: Set<Key>,
    val ticks: Int,
    val start: Pair<Double, Int> = 18.5 to 1,
    val xRot: Float = 0.0f,
    val buildTicks: Int = 2,
    val settleTicks: Int = 10,
    val armWhen: (LocalPlayer) -> Boolean = { true },
    val prepare: GameTestScope.() -> Unit = {},
    val cleanUp: GameTestScope.() -> Unit = {},
    val build: (Lane) -> Unit,
) {
    fun input() = SimulatedInput(
        Input.EMPTY.copy(
            forward = Key.FORWARD in keys,
            left = Key.LEFT in keys,
            jump = Key.JUMP in keys,
            sneak = Key.SNEAK in keys,
            sprint = Key.SPRINT in keys,
        ),
    )
}

private val walk = setOf(Key.FORWARD)
private val sprint = setOf(Key.FORWARD, Key.SPRINT)
private val sprintJump = setOf(Key.FORWARD, Key.SPRINT, Key.JUMP)
private val effects = listOf("speed", "jump_boost", "slow_falling")

internal val scenarios = listOf(
    Scenario("sprint jumping from a standstill", sprintJump, ticks = 50) { lane ->
        lane.floor(LANE_START, LANE_END)
    },
    Scenario("strafing while walking", setOf(Key.FORWARD, Key.LEFT), ticks = 20) { lane ->
        lane.fill(fromX = LANE_START, fromHeight = 0, toX = LANE_END, toHeight = 0, block = "stone", halfWidth = 3)
    },
    Scenario("sneaking up to a ledge", setOf(Key.FORWARD, Key.SNEAK), ticks = 60, start = 18.5 to 3) { lane ->
        lane.fill(fromX = LANE_START, fromHeight = 0, toX = 20, toHeight = 2, block = "stone")
    },
    Scenario("walking off a ledge", walk, ticks = 50, start = 18.5 to 8) { lane ->
        lane.fill(fromX = LANE_START, fromHeight = 0, toX = 20, toHeight = 7, block = "stone")
    },
    Scenario("stepping up slabs and running into a wall", sprint, ticks = 100) { lane ->
        lane.floor(LANE_START, LANE_END)
        lane.fill(fromX = 24, fromHeight = 1, toX = 26, toHeight = 1, block = "stone_slab")
        lane.fill(fromX = 27, fromHeight = 1, toX = 29, toHeight = 1, block = "stone")
        lane.fill(fromX = 36, fromHeight = 1, toX = 36, toHeight = 3, block = "stone")
    },
    Scenario("jumping into a pool and swimming", setOf(Key.FORWARD, Key.JUMP), ticks = 80, start = 18.5 to 4) { lane ->
        lane.fill(fromX = LANE_START, fromHeight = 0, toX = 21, toHeight = 3, block = "stone", halfWidth = 2)
        lane.pool(22, 30, depth = 3)
    },
    Scenario(
        "sprint swimming under water",
        sprint,
        ticks = 40,
        start = 23.5 to 3,
        xRot = 5.0f,
    ) { lane ->
        lane.pool(22, 32, depth = 5)
    },
    Scenario("drifting in flowing water", emptySet(), ticks = 40, start = 19.5 to 1, buildTicks = 100) { lane ->
        lane.floor(LANE_START, LANE_END)
        lane.fill(fromX = LANE_START, fromHeight = 1, toX = 40, toHeight = 2, block = "glass")
        lane.fill(fromX = 17, fromHeight = 1, toX = 39, toHeight = 2, block = "air", halfWidth = 0)
        lane.fill(fromX = 17, fromHeight = 1, toX = 17, toHeight = 1, block = "water", halfWidth = 0)
    },
    Scenario("climbing a ladder and dropping behind it", walk, ticks = 90, start = 20.5 to 1) { lane ->
        lane.floor(LANE_START, LANE_END)
        lane.fill(fromX = 24, fromHeight = 1, toX = 24, toHeight = 8, block = "stone")
        lane.fill(fromX = 23, fromHeight = 1, toX = 23, toHeight = 8, block = "ladder[facing=west]", halfWidth = 0)
    },
    Scenario(
        "sprint jumping over soul sand, ice, slime, honey and into cobwebs",
        sprintJump,
        ticks = 160,
    ) { lane ->
        lane.floor(LANE_START, LANE_END)
        lane.floor(21, 24, "soul_sand")
        lane.floor(25, 28, "packed_ice")
        lane.floor(29, 32, "slime_block")
        lane.floor(33, 36, "honey_block")
        lane.fill(fromX = 39, fromHeight = 1, toX = 39, toHeight = 2, block = "cobweb")
    },
    Scenario(
        "bouncing on slime",
        emptySet(),
        ticks = 80,
        start = 18.5 to 10,
        settleTicks = 3,
        armWhen = { player -> player.fallDistance > 0.3 },
    ) { lane ->
        lane.floor(LANE_START, 22, "slime_block")
    },
    Scenario(
        "falling onto the edge of a slab",
        walk,
        ticks = 40,
        start = 18.5 to 8,
        armWhen = { player -> player.fallDistance > 0.3 },
    ) { lane ->
        lane.fill(fromX = LANE_START, fromHeight = 0, toX = 20, toHeight = 7, block = "stone")
        lane.floor(21, 22)
        lane.fill(fromX = 23, fromHeight = 1, toX = 24, toHeight = 1, block = "stone_slab")
    },
    Scenario(
        "sprint jumping with speed, jump boost and slow falling",
        sprintJump,
        ticks = 80,
        prepare = {
            awaitClient("the effects", SETTLE_TIMEOUT_TICKS) { client ->
                checkNotNull(client.player).activeEffects.size == effects.size
            }
        },
        cleanUp = { run("effect clear @p") },
    ) { lane ->
        lane.floor(LANE_START, LANE_END)
        effects.forEach { effect -> lane.command("effect give @p minecraft:$effect 600 1 true") }
    },
    Scenario(
        "gliding with an elytra",
        walk,
        ticks = 60,
        start = 18.5 to 70,
        xRot = 15.0f,
        settleTicks = 3,
        armWhen = { player -> player.isFallFlying },
        prepare = {
            awaitClient("the fall", SETTLE_TIMEOUT_TICKS) { client ->
                checkNotNull(client.player).deltaMovement.y < -0.5
            }
            input.holdKey { options -> options.keyJump }
            ticks(2)
            input.releaseKey { options -> options.keyJump }
        },
        cleanUp = { run("item replace entity @p armor.chest with minecraft:air") },
    ) { lane ->
        lane.command("item replace entity @p armor.chest with minecraft:elytra")
    },
)
