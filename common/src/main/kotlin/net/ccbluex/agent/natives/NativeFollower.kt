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

package net.ccbluex.agent.natives

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.PacedTurning
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * How a tick of a [NativeFollower] went, in the library's order; a route is cut at a step that is no longer possible.
 *
 * @agent claude-opus-5-6
 */
internal enum class NativeStatus { MOVING, BLOCKED, ARRIVED, LOST, STUCK, CUT }

/**
 * Walks [route] in the library, which simulates the next ticks of every way to press the keys and takes the best.
 *
 * @agent claude-opus-5-6
 */
internal class NativeFollower(val route: Route, breakTicks: FloatArray, terrain: MemorySegment) {

    private val segment: MemorySegment = Arena.ofConfined().use { arena ->
        val with = NativeAbilities(arena, route.abilities, canOpenDoors = true, breakTicks)
        val changed = route.steps.changedBlocks()
        val cells = arena.allocate(JAVA_INT, changed.size * 3L)
        changed.forEachIndexed { index, pos -> cells.setBlockPos(index * BLOCK_POS, pos) }
        val start = arena.allocateFrom(JAVA_DOUBLE, route.start.x, route.start.y, route.start.z)
        create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(
                terrain, with.numbers, with.traits, with.breakTicks, with.breakCount, with.cells, start,
                route.steps.write(arena), route.steps.size, cells, changed.size, out,
            )
        }
    }

    fun skipTo(index: Int) {
        NativeLibrary.check(SKIP_TO.invoke(segment, index) as Int)
    }

    /**
     * One tick of [body], which changes blocks with [hands]; without them it stops in front of such steps.
     */
    fun tick(terrain: MemorySegment, body: NativeBody, hands: NativeHands? = null): NativeStatus {
        val status = if (hands == null) {
            tick(terrain, body, MemorySegment.NULL)
        } else {
            HandTable.during(hands) { tick(terrain, body, HandTable.table) }
        }
        return NativeStatus.entries[NativeLibrary.check(status)]
    }

    private fun tick(terrain: MemorySegment, body: NativeBody, hands: MemorySegment): Int =
        TICK.invoke(segment, terrain, body.traits, body.player.segment, body.view, hands, body.pressed) as Int

    private companion object {
        val NEW = NativeLibrary.function(
            "ma_follower_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT,
            ADDRESS, JAVA_INT, ADDRESS,
        )
        val FREE = NativeLibrary.function("ma_follower_free", ADDRESS)
        val SKIP_TO = NativeLibrary.function("ma_follower_skip_to", ADDRESS, JAVA_INT)
        val TICK = NativeLibrary.function(
            "ma_follower_tick", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
        )
    }
}

/**
 * How long the blocks [route] breaks take in [level]; the library takes any other block for one that stays.
 *
 * @agent claude-opus-5-6
 */
internal fun LiveBlocks.breakTicks(route: Route, level: Level): FloatArray {
    val broken = route.steps.flatMap { it.breaks }
    if (broken.isEmpty()) return FloatArray(0)
    val ticks = FloatArray(registry.stateCount) { Float.POSITIVE_INFINITY }
    for ((pos, id) in stateIds(broken)) {
        val needed = route.abilities.breakTicks.applyAsDouble(level.getBlockState(pos))
        ticks[id] = if (needed.isFinite()) needed.toFloat() else 1f
    }
    return ticks
}

/**
 * What the library reads and writes each tick of a player: where it is, how it moves and turns, and the keys.
 *
 * @agent claude-opus-5-6
 */
internal class NativeBody {

    private val arena = Arena.ofAuto()
    val player = NativePlayer(arena.allocate(NativePlayer.SIZE, NativePlayer.ALIGNMENT))
    val traits: MemorySegment = arena.allocate(MotionTraits.SIZE, NativePlayer.ALIGNMENT)
    val view: MemorySegment = arena.allocate(VIEW, NativePlayer.ALIGNMENT)
    val pressed: MemorySegment = arena.allocate(PRESSED, NativePlayer.ALIGNMENT)

    /**
     * The keys act along [yRot], and the next tick along where [turning] gets from there in steps of [viewStep];
     * [stray] is how far a look strays from the way walked.
     */
    fun setView(yRot: Float, xRot: Float, turning: PacedTurning, viewStep: Float, stray: Float, reach: Double = 0.0) {
        view.set(JAVA_DOUBLE, 0, reach)
        view.set(JAVA_FLOAT, 8, yRot)
        view.set(JAVA_FLOAT, 12, xRot)
        view.set(JAVA_FLOAT, 16, yRot)
        view.set(JAVA_FLOAT, 20, xRot)
        view.set(JAVA_FLOAT, 24, turning.most)
        view.set(JAVA_FLOAT, 28, turning.xRotMost)
        view.set(JAVA_FLOAT, 32, turning.share)
        view.set(JAVA_FLOAT, 36, turning.least)
        view.set(JAVA_FLOAT, 40, viewStep)
        view.set(JAVA_FLOAT, 44, stray)
        view.set(JAVA_BYTE, 48, 1)
    }

    /**
     * The server knows the rotation [sent], the keys act along [movementYRot], and blocks are in [reach].
     *
     * @agent claude-opus-5-6
     */
    fun setView(sent: ViewRotation, movementYRot: Float, reach: Double) {
        view.set(JAVA_DOUBLE, 0, reach)
        view.set(JAVA_FLOAT, 8, sent.yRot)
        view.set(JAVA_FLOAT, 12, sent.xRot)
        view.set(JAVA_FLOAT, 16, movementYRot)
        view.set(JAVA_FLOAT, 20, sent.xRot)
        view.set(JAVA_BYTE, 48, 1)
    }

    /**
     * The keys of this tick, acting along [yRot].
     *
     * @agent claude-opus-5-6
     */
    fun input(yRot: Float): Input {
        val keys = MovementKeys()
        press(keys, yRot)
        return keys.toInput(isSprinting && !keys.sneak)
    }

    /**
     * The keys of this tick, acting along [yRot].
     */
    fun press(keys: MovementKeys, yRot: Float) {
        val (forward, left) = pressed.get(JAVA_BYTE, 8) to pressed.get(JAVA_BYTE, 9)
        val input = Input(forward > 0, forward < 0, left > 0, left < 0, jump = false, shift = false, sprint = false)
        keys.directionalInput = input.turned(pressed.get(JAVA_FLOAT, 0), yRot)
        keys.jump = pressed.get(JAVA_BYTE, 10).toInt() != 0
        keys.sneak = pressed.get(JAVA_BYTE, 11).toInt() != 0
    }

    /**
     * Whether [look] aims at a block to change.
     */
    val isWorking: Boolean get() = pressed.get(JAVA_BYTE, 32).toInt() == 2

    val isSprinting: Boolean get() = pressed.get(JAVA_BYTE, 12).toInt() != 0

    val look: ViewRotation? get() = when (pressed.get(JAVA_BYTE, 32).toInt()) {
        0 -> null
        else -> ViewRotation(pressed.get(JAVA_FLOAT, 16), pressed.get(JAVA_FLOAT, 20))
    }

    /**
     * Whether [look] is a quick turn that has to land now.
     *
     * @agent claude-opus-5-6
     */
    val isFlick: Boolean get() = pressed.get(JAVA_BYTE, 32).toInt() == 3

    val index: Int get() = pressed.get(JAVA_INT, 24)

    /**
     * How many ticks in a row the player did not get to where the library expected it.
     */
    val surprises: Int get() = pressed.get(JAVA_INT, 28)

    val isFlying: Boolean get() = pressed.get(JAVA_BYTE, 33).toInt() != 0

    private companion object {
        const val VIEW = 56L
        const val PRESSED = 40L
    }
}
