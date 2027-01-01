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

import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandles

/**
 * What the library asks of a player while it decides a tick, on the thread and inside the call that ticks it.
 *
 * @agent claude-opus-5-6
 */
internal interface NativeActions {
    fun isOpponent(entity: Int): Boolean = false
    fun isCooling(item: Int): Boolean = false
    fun select(slot: Int) {}
    fun swap(slot: Int, hotbar: Int) {}
    fun attack(entity: Int) {}
    fun swing() {}
    fun useItem(hand: InteractionHand): NativeUse = NativeUse.REFUSED
    fun useItemOn(hit: BlockHitResult): Boolean = false
    fun releaseItem() {}

    /**
     * What the host's score at [index] of the list [kind] gives [candidate].
     */
    fun score(kind: Int, index: Int, candidate: NativeCandidate): Double = 0.0

    /**
     * It hits [entity] first from now on, or moves another way if that is null, mostly for [reason].
     */
    fun decided(entity: Int?, score: Double, reason: String) {}

    /**
     * Whether two players are on the same side.
     */
    fun areAllies(first: Int, second: Int): Boolean = false

    fun requiredHitChance(distance: Double, overdrawnTicks: Int): Double = 0.0

    /**
     * Where someone goes by what the host knows, while the library asks for it.
     */
    fun mixture(): Mixture? = null
}

/**
 * What became of using an item, in the library's order.
 *
 * @agent claude-opus-5-6
 */
internal enum class NativeUse { REFUSED, DONE, HELD }

/**
 * A move, an opponent or a blast the library weighs.
 *
 * @agent claude-opus-5-6
 */
internal class NativeCandidate(private val segment: MemorySegment) {
    val position: Vec3 get() = segment.vector(0)
    val distance: Double get() = segment.get(JAVA_DOUBLE, 24)
    val reach: Double get() = segment.get(JAVA_DOUBLE, 32)
    val entity: Int get() = segment.get(JAVA_INT, 40)
    val forward: Int get() = segment.get(JAVA_BYTE, 44).toInt()
    val left: Int get() = segment.get(JAVA_BYTE, 45).toInt()

    fun has(flag: Int): Boolean = segment.get(JAVA_BYTE, 46L + flag).toInt() != 0

    companion object {
        const val SIZE = 56L
    }
}

/**
 * The functions behind the library's table of actions. All players share them: they act for the one whose [during] the
 * thread is in. Nothing may throw into the library, so an exception waits until the call is back.
 *
 * @agent claude-opus-5-6
 */
internal object Upcalls {
    private class Call(val actions: NativeActions) {
        var thrown: Throwable? = null
    }

    private val current = ThreadLocal<Call>()

    /**
     * Runs [call] of the library with [actions] for what it asks.
     */
    fun <T> during(actions: NativeActions, call: () -> T): T {
        val outer = current.get()
        val own = Call(actions)
        current.set(own)
        val result = try {
            call()
        } finally {
            if (outer == null) current.remove() else current.set(outer)
        }
        own.thrown?.let { throw it }
        return result
    }

    private inline fun <T> act(none: T, act: NativeActions.() -> T): T {
        val call = current.get()
        if (call == null || call.thrown != null) return none
        return try {
            call.actions.act()
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            call.thrown = e
            none
        }
    }

    private fun flag(value: Boolean): Int = if (value) 1 else 0

    @JvmStatic
    fun isOpponent(entity: Int): Int = act(0) { flag(isOpponent(entity)) }

    @JvmStatic
    fun isCooling(item: Int): Int = act(0) { flag(isCooling(item)) }

    @JvmStatic
    fun select(slot: Int): Unit = act(Unit) { select(slot) }

    @JvmStatic
    fun swap(slot: Int, hotbar: Int): Unit = act(Unit) { swap(slot, hotbar) }

    @JvmStatic
    fun attack(entity: Int): Unit = act(Unit) { attack(entity) }

    @JvmStatic
    fun swing(): Unit = act(Unit) { swing() }

    @JvmStatic
    fun useItem(hand: Int): Int =
        act(0) { useItem(if (hand == 0) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND).ordinal }

    @JvmStatic
    fun useItemOn(hit: MemorySegment): Int = act(0) {
        val block = hit.reinterpret(HIT)
        flag(
            useItemOn(
                BlockHitResult(block.vector(0), Direction.entries[block.get(JAVA_INT, 36)], block.blockPos(24), false),
            ),
        )
    }

    @JvmStatic
    fun releaseItem(): Unit = act(Unit) { releaseItem() }

    @JvmStatic
    fun score(kind: Int, index: Int, candidate: MemorySegment): Double =
        act(0.0) { score(kind, index, NativeCandidate(candidate.reinterpret(NativeCandidate.SIZE))) }

    @JvmStatic
    fun decided(entity: Int, score: Double, reason: MemorySegment, length: Int): Unit =
        act(Unit) {
            val name = reason.reinterpret(length.toLong()).toArray(JAVA_BYTE).decodeToString()
            decided(entity.takeIf { it >= 0 }, score, name)
        }

    @JvmStatic
    fun areAllies(first: Int, second: Int): Int = act(0) { flag(areAllies(first, second)) }

    @JvmStatic
    fun requiredHitChance(distance: Double, overdrawnTicks: Int): Double =
        act(1.0) { requiredHitChance(distance, overdrawnTicks) }

    @JvmStatic
    fun offsetsAfter(ticks: Double, offsets: MemorySegment, capacity: Int): Int = act(0) {
        val mixture = mixture() ?: return@act 0
        val count = minOf(capacity, mixture.modeCount)
        val to = offsets.reinterpret(count * OFFSET)
        for (mode in 0 until count) {
            val offset = mode * OFFSET
            to.setVector(offset, mixture.offsetAt(mode, ticks))
            to.setVector(offset + 24, mixture.deviationAt(mode, ticks))
            to.set(JAVA_DOUBLE, offset + 48, mixture.weight(mode))
            to.set(JAVA_DOUBLE, offset + 56, mixture.correlationAt(mode, ticks))
        }
        count
    }

    @JvmStatic
    fun offsetAfter(ticks: Double, offset: MemorySegment): Unit =
        act(Unit) { mixture()?.let { offset.reinterpret(VECTOR).setVector(0, it.offsetAt(ticks)) } }

    private const val HIT = 40L
    private const val OFFSET = 64L
    private const val VECTOR = 24L

    /**
     * The table, as the library reads it.
     */
    val table: MemorySegment by lazy {
        val stubs = listOf(
            stub("isOpponent", FunctionDescriptor.of(JAVA_INT, JAVA_INT)),
            stub("isCooling", FunctionDescriptor.of(JAVA_INT, JAVA_INT)),
            stub("select", FunctionDescriptor.ofVoid(JAVA_INT)),
            stub("swap", FunctionDescriptor.ofVoid(JAVA_INT, JAVA_INT)),
            stub("attack", FunctionDescriptor.ofVoid(JAVA_INT)),
            stub("swing", FunctionDescriptor.ofVoid()),
            stub("useItem", FunctionDescriptor.of(JAVA_INT, JAVA_INT)),
            stub("useItemOn", FunctionDescriptor.of(JAVA_INT, ADDRESS)),
            stub("releaseItem", FunctionDescriptor.ofVoid()),
            stub("score", FunctionDescriptor.of(JAVA_DOUBLE, JAVA_INT, JAVA_INT, ADDRESS)),
            stub("decided", FunctionDescriptor.ofVoid(JAVA_INT, JAVA_DOUBLE, ADDRESS, JAVA_INT)),
            stub("areAllies", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT)),
            stub("requiredHitChance", FunctionDescriptor.of(JAVA_DOUBLE, JAVA_DOUBLE, JAVA_INT)),
            stub("offsetsAfter", FunctionDescriptor.of(JAVA_INT, JAVA_DOUBLE, ADDRESS, JAVA_INT)),
            stub("offsetAfter", FunctionDescriptor.ofVoid(JAVA_DOUBLE, ADDRESS)),
        )
        Arena.global().allocate(ADDRESS, stubs.size + 1L).also { table ->
            stubs.forEachIndexed { index, stub -> table.setAtIndex(ADDRESS, index + 1L, stub) }
        }
    }

    /**
     * The [name]d function as the library calls it, with the table's context first.
     */
    private fun stub(name: String, descriptor: FunctionDescriptor): MemorySegment {
        val function = MethodHandles.lookup().findStatic(Upcalls::class.java, name, descriptor.toMethodType())
        val called = MethodHandles.dropArguments(function, 0, MemorySegment::class.java)
        return Linker.nativeLinker().upcallStub(called, descriptor.insertArgumentLayouts(0, ADDRESS), Arena.global())
    }
}
