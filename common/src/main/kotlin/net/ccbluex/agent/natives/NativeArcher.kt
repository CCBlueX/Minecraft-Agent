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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * How what is shot flies: [speed] and [gravity] in blocks a tick, of which [drag] is left after each.
 *
 * @agent claude-opus-5-6
 */
internal class NativeShot(val speed: Double, val gravity: Double, val drag: Double, val slowsFirst: Boolean)

/**
 * Where to look for a hit, how likely that is, and how long the shot flies.
 *
 * @agent claude-opus-5-6
 */
internal class NativeAim(val rotation: ViewRotation, val hitChance: Double, val flightTicks: Double)

/**
 * The library's aim at the entities [senses] show, which have to be shown anew before every [tick]. It aims at
 * [aimHeight] of a target's height, or where a hit is likeliest if that is null.
 *
 * @agent claude-opus-5-6
 */
internal class NativeArcher(val senses: NativeSenses, aimHeight: Double? = null) {
    private val arena = Arena.ofAuto()
    private val numbers = arena.allocate(SHOT, Long.SIZE_BYTES.toLong())
    private val aim = arena.allocate(AIM, Long.SIZE_BYTES.toLong())
    private val position = arena.allocate(JAVA_DOUBLE, 3)
    val body = NativeBody()
    private val segment: MemorySegment = create(Arena.ofAuto(), FREE) { out ->
        NEW.invoke(senses.segment, Upcalls.table, aimHeight ?: Double.NaN, out)
    }

    /**
     * Sees everyone once a tick, before anything else is asked; what it shows is [lag] ticks old.
     */
    fun tick(terrain: MemorySegment, lag: Double) {
        NativeLibrary.check(
            TICK.invoke(
                segment, senses.segment, terrain, body.traits, body.player.segment, body.view, lag,
            ) as Int,
        )
    }

    fun blockPlaced(pos: BlockPos) {
        val cell = MemorySegment.ofArray(intArrayOf(pos.x, pos.y, pos.z))
        NativeLibrary.check(BLOCK_PLACED.invoke(segment, cell) as Int)
    }

    fun clear() {
        NativeLibrary.check(CLEAR.invoke(segment) as Int)
    }

    /**
     * Where [target] is in [ticks], null if nobody can tell.
     */
    fun positionInTicks(target: Int, ticks: Double): Vec3? {
        val status = EXPECT.invoke(segment, senses.segment, target, ticks, position) as Int
        return if (NativeLibrary.check(status) == 0) null else position.vector(0)
    }

    /**
     * The look for a [shot] that leaves next tick; [clearance] is how free its way has to be: 0 not at all, 1 where it
     * flies, 2 on all sides too.
     */
    fun aimAt(target: Int, shot: NativeShot, clearance: Int): NativeAim? {
        write(shot)
        val status = AIM_AT.invoke(segment, senses.segment, target, numbers, clearance.toByte(), aim) as Int
        if (NativeLibrary.check(status) == 0) return null
        val rotation = ViewRotation(aim.get(JAVA_FLOAT, 16), aim.get(JAVA_FLOAT, 20))
        return NativeAim(rotation, aim.get(JAVA_DOUBLE, 0), aim.get(JAVA_DOUBLE, 8))
    }

    /**
     * Whether a [shot] let go now is worth it, after [overdrawnTicks] in which it could have left.
     */
    fun shouldShoot(target: Int, shot: NativeShot, overdrawnTicks: Int): Boolean {
        write(shot)
        val status = SHOULD_SHOOT.invoke(segment, senses.segment, target, numbers, overdrawnTicks) as Int
        return NativeLibrary.check(status) != 0
    }

    private fun write(shot: NativeShot) {
        numbers.set(JAVA_DOUBLE, 0, shot.speed)
        numbers.set(JAVA_DOUBLE, 8, shot.gravity)
        numbers.set(JAVA_DOUBLE, 16, shot.drag)
        numbers.set(JAVA_BYTE, 24, if (shot.slowsFirst) 1 else 0)
    }

    private companion object {
        const val SHOT = 32L
        const val AIM = 24L
        val NEW = NativeLibrary.function("ma_archer_new", ADDRESS, ADDRESS, JAVA_DOUBLE, ADDRESS)
        val FREE = NativeLibrary.function("ma_archer_free", ADDRESS)
        val TICK = NativeLibrary.function(
            "ma_archer_tick", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_DOUBLE,
        )
        val BLOCK_PLACED = NativeLibrary.critical("ma_archer_block_placed", ADDRESS, ADDRESS)
        val CLEAR = NativeLibrary.function("ma_archer_clear", ADDRESS)
        val EXPECT = NativeLibrary.function("ma_archer_expect", ADDRESS, ADDRESS, JAVA_INT, JAVA_DOUBLE, ADDRESS)
        val AIM_AT =
            NativeLibrary.function("ma_archer_aim", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_BYTE, ADDRESS)
        val SHOULD_SHOOT =
            NativeLibrary.function("ma_archer_should_shoot", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT)
    }
}
