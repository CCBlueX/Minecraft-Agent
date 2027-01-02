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

import net.ccbluex.agent.natives.NativeCourse
import net.ccbluex.agent.natives.NativeEffort
import net.ccbluex.agent.natives.NativeFinish
import net.ccbluex.agent.natives.NativeInput
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativePlayer
import net.ccbluex.agent.natives.NativeRun
import net.ccbluex.agent.natives.NativeTurning
import net.ccbluex.agent.natives.nativeRun
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.v26_4_1.fabric.ClientNavigation
import net.ccbluex.agent.v26_4_1.motionTraits
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.v26_4_1.toNative
import net.ccbluex.agent.world.Input
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.ServerGameTest
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.client.Minecraft
import net.minecraft.client.Options
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.function.Consumer
import net.minecraft.world.phys.AABB as McAABB

private const val NATIVE = "net.ccbluex.agent.native"
private const val SETTLE_TICKS = 20
private const val LOAD_TIMEOUT = 200
private val EFFORT = NativeEffort(ticks = 5_000_000)

/**
 * The client presses the keys of runs the native library worked out and has to be where the library says after every
 * tick, to the last bit, and reach the finish in the same tick.
 *
 * @agent claude-opus-5-6
 */
internal val parkourRun: GameTestScope.() -> Unit = {
    if (System.getProperty(NATIVE) == "none") {
        logger.info("No parkour runs without the native library")
    } else {
        context.onClient { ClientNavigation() }
        await(context, LOAD_TIMEOUT, "The native library did not load") { NativeLibrary.isAvailable }
        val failures = nativeRunCourses.mapNotNull { course -> play(course)?.let { "${course.name}: $it" } }
        check(failures.isEmpty()) { "The game moves unlike the native library:\n" + failures.joinToString("\n") }
    }
}

/**
 * @agent claude-opus-5-6
 */
public class ParkourRunGameTest : ServerGameTest(parkourRun)

/**
 * A run from the middle of the block at x 0, z 0 to the blocks [end] is above, its height counted from there, over
 * or through every block of [uses].
 *
 * @agent claude-opus-5-6
 */
private class NativeRunCourse(
    val name: String,
    val end: BlockPos,
    val uses: Set<Block> = emptySet(),
    val turning: NativeTurning = NativeTurning(),
    val build: GameTestScope.(y: Int) -> Unit,
)

private val nativeRunCourses = listOf(
    NativeRunCourse("jumps around a corner", BlockPos(9, 1, 13), turning = NativeTurning(30f, first = 180f)) { y ->
        setBlock(BlockPos(4, y, 0), "minecraft:stone")
        setBlock(BlockPos(8, y, 1), "minecraft:oak_fence")
        setBlock(BlockPos(11, y + 1, 4), "minecraft:stone_slab")
        setBlock(BlockPos(10, y, 8), "minecraft:stone")
        setBlock(BlockPos(9, y, 13), "minecraft:stone")
    },
    NativeRunCourse("ice below a low ceiling", BlockPos(22, 1, 0), setOf(Blocks.PACKED_ICE)) { y ->
        fill(BlockPos(1, y, -1), BlockPos(8, y, 1), "minecraft:packed_ice")
        fill(BlockPos(2, y + 3, -1), BlockPos(8, y + 3, 1), "minecraft:stone")
        fill(BlockPos(12, y, 0), BlockPos(14, y, 0), "minecraft:blue_ice")
        setBlock(BlockPos(13, y + 3, 0), "minecraft:stone")
        setBlock(BlockPos(18, y, 0), "minecraft:slime_block")
        setBlock(BlockPos(22, y, 0), "minecraft:stone")
    },
    NativeRunCourse("up a ladder and through water", BlockPos(15, 7, 0), setOf(Blocks.LADDER, Blocks.WATER)) { y ->
        fill(BlockPos(4, y - 3, -5), BlockPos(13, y + 5, 5), "minecraft:stone")
        fill(BlockPos(3, y + 1, 0), BlockPos(3, y + 5, 0), "minecraft:ladder[facing=west]")
        fill(BlockPos(5, y + 3, 0), BlockPos(12, y + 5, 0), "minecraft:water")
        fill(BlockPos(7, y + 6, -8), BlockPos(10, y + 9, 8), "minecraft:stone")
        setBlock(BlockPos(15, y + 6, 0), "minecraft:stone")
    },
)

/**
 * What went wrong on [course], null if nothing did.
 *
 * @agent claude-opus-5-6
 */
private fun GameTestScope.play(course: NativeRunCourse): String? {
    val y = origin.y + 8
    fillArea(BlockPos(-4, y - 6, -9), BlockPos(28, y + 10, 18), "minecraft:air")
    fill(BlockPos(-1, y, -1), BlockPos(0, y, 1), "minecraft:stone")
    course.build(this, y)
    setBlock(BlockPos(-4, y - 6, -5), "minecraft:glowstone")
    awaitServer("block -4 ${y - 6} -5 minecraft:glowstone")
    moveTo(Vec3(0.5, y + 1.0, 0.5), yRot = -90f)
    ticks(SETTLE_TICKS)

    val end = course.end.above(y)
    val finish = McAABB(end).expandTowards(0.0, 1.0, 0.0)
    val (start, search) = client { client ->
        val player = checkNotNull(client.player)
        val blocks = player.level().toAgent().snapshot(-8, y - 8, -12, 31, y + 15, 23)
        val start = player.toNative()
        val asked = NativeCourse(start, NativeFinish.Inside(finish.toAgent()), player.yRot, turning = course.turning)
        start.pos to checkNotNull(nativeRun(
            blocks, player.motionTraits(), asked, EFFORT, newKotlinSearch = { error("the library gave up") },
        ) { it })
    }
    var outcome = search.advance()
    while (outcome == Outcome.Searching) outcome = search.advance()
    val run = (outcome as? Outcome.Found)?.value ?: return "no run was found, $outcome"

    val playback = Playback(run, finish)
    try {
        client { client ->
            val player = checkNotNull(client.player)
            check(player.position().toAgent() == start) { "The player moved meanwhile" }
            val used = run.path.flatMapTo(HashSet()) { at ->
                val pos = at.pos.toMinecraft()
                listOf(pos, pos.subtract(0.0, 0.5, 0.0)).map { player.level().getBlockState(BlockPos.containing(it)) }
            }
            val missed = course.uses.filter { block -> used.none { it.`is`(block) } }
            check(missed.isEmpty()) { "The run went past $missed" }
            playback.start()
        }
        await(context, run.inputs.size + SETTLE_TICKS, "The run did not end") { playback.isDone }
    } finally {
        context.onClient { playback.stop(it) }
    }
    logTicks("parkour run ${course.name}", run.inputs.size)
    return playback.difference()
}

/**
 * Presses the keys of [run] tick by tick and notes where they take the player. Only on the client thread.
 *
 * @agent claude-opus-5-6
 */
private class Playback(private val run: NativeRun, private val finish: McAABB) {

    private val states = ArrayList<String>()
    private var arrival: Int? = null

    val isDone: Boolean get() = states.size == run.inputs.size

    private val press = Runnable {
        val client = Minecraft.getInstance()
        val input = run.inputs.getOrNull(states.size) ?: NativeInput(Input.EMPTY, run.inputs.last().yRot)
        client.options.press(input.keys)
        client.player?.run {
            yRot = input.yRot
            xRot = input.xRot
        }
    }

    private val record = Consumer<LocalPlayer> { player ->
        if (isDone) return@Consumer
        states += describe(player)
        if (arrival == null && player.boundingBox.intersects(finish)) arrival = states.size
    }

    fun start() {
        GameTicks.clientTick.add(press)
        GameTicks.afterPlayerTick.add(record)
    }

    fun stop(client: Minecraft) {
        GameTicks.clientTick.remove(press)
        GameTicks.afterPlayerTick.remove(record)
        client.options.press(Input.EMPTY)
    }

    fun difference(): String? {
        val told = run.path.map(::describe)
        val tick = told.indices.firstOrNull { told[it] != states[it] }
        return when {
            tick != null -> "after tick ${tick + 1} of ${told.size} with ${run.inputs[tick]} the player is\n" +
                "  ${states[tick]}, not\n  ${told[tick]}"
            arrival != told.size -> "the finish was reached in tick $arrival, not ${told.size}"
            else -> null
        }
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun Options.press(keys: Input) {
    keyUp.isDown = keys.forward
    keyDown.isDown = keys.backward
    keyLeft.isDown = keys.left
    keyRight.isDown = keys.right
    keyJump.isDown = keys.jump
    keyShift.isDown = keys.shift
    keySprint.isDown = keys.sprint
}

/**
 * @agent claude-opus-5-6
 */
private fun describe(player: Player) = listOf(
    player.position().toAgent(), player.deltaMovement.toAgent(), player.onGround(), player.horizontalCollision,
    player.isSprinting, player.isSwimming, player.fallDistance,
).joinToString()

/**
 * @agent claude-opus-5-6
 */
private fun describe(player: NativePlayer) = listOf(
    player.pos, player.deltaMovement, player.onGround, player.horizontalCollision, player.isSprinting,
    player.isSwimming, player.fallDistance,
).joinToString()
