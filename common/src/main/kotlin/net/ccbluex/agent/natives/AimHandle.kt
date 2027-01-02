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
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.shoot.Aim
import net.ccbluex.agent.skills.shoot.Clearance
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * From where a shot leaves: the eyes are at [eye] and go on by [step] a tick, the server adds [movement] to the shot.
 *
 * @agent claude-opus-5-6
 */
internal class Stance(val eye: Vec3, val step: Vec3, val movement: Vec3)

/**
 * The library's aim at the entities [senses] show, which have to be shown anew before every [tick]. It aims at
 * [aimHeight] of a target's height, or where a hit is likeliest if that is null, and asks [host] for the rest.
 *
 * @agent claude-opus-5-6
 */
internal class AimHandle(val senses: PlayerSenses, private val host: PlayerActions, aimHeight: Double?) {
    private val arena = Arena.ofAuto()
    private val request = arena.allocate(REQUEST, Long.SIZE_BYTES.toLong())
    private val mixture = arena.allocate(MIXTURE, Long.SIZE_BYTES.toLong())
    private val aim = arena.allocate(AIM, Long.SIZE_BYTES.toLong())
    private val position = arena.allocate(JAVA_DOUBLE, 3)
    val body = BodyBuffer()
    private val segment: MemorySegment = create(Arena.ofAuto(), FREE) { out ->
        NEW.invoke(senses.segment, ActionTable.table, aimHeight ?: Double.NaN, out)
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
        val status = ActionTable.during(host) { EXPECT.invoke(segment, senses.segment, target, ticks, position) as Int }
        return if (NativeLibrary.check(status) == 0) null else position.vector(0)
    }

    /**
     * The look for a [shot] that leaves in [delay] ticks, where [mixture] is weighed against what the library expects.
     */
    fun aimAt(
        target: Int,
        shot: Shot,
        stance: Stance,
        clearance: Clearance,
        delay: Int,
        mixture: Mixture?,
    ): Aim? {
        write(target, shot, stance, clearance, delay)
        val status = ActionTable.during(host) {
            AIM_AT.invoke(segment, senses.segment, request, write(mixture), aim) as Int
        }
        if (NativeLibrary.check(status) == 0) return null
        val rotation = ViewRotation(aim.get(JAVA_FLOAT, 16), aim.get(JAVA_FLOAT, 20))
        return Aim(rotation, aim.get(JAVA_DOUBLE, 0), aim.get(JAVA_DOUBLE, 8))
    }

    /**
     * Whether a [shot] let go now along [view] is worth it, after [overdrawnTicks] in which it could have left.
     */
    fun shouldShoot(
        target: Int,
        shot: Shot,
        stance: Stance,
        mixture: Mixture?,
        view: ViewRotation,
        overdrawnTicks: Int,
    ): Boolean {
        write(target, shot, stance, Clearance.ANY, delay = 0)
        val status = ActionTable.during(host) {
            SHOULD_SHOOT.invoke(
                segment, senses.segment, request, write(mixture), view.yRot, view.xRot, overdrawnTicks,
            ) as Int
        }
        return NativeLibrary.check(status) != 0
    }

    /**
     * Whether the aim has settled at [view], however likely a hit is.
     */
    fun isSteady(target: Int, shot: Shot, stance: Stance, view: ViewRotation, overdrawnTicks: Int): Boolean {
        write(target, shot, stance, Clearance.ANY, delay = 0)
        val status = ActionTable.during(host) {
            IS_STEADY.invoke(segment, senses.segment, request, view.yRot, view.xRot, overdrawnTicks) as Int
        }
        return NativeLibrary.check(status) != 0
    }

    private fun write(target: Int, shot: Shot, stance: Stance, clearance: Clearance, delay: Int) {
        request.set(JAVA_DOUBLE, 0, shot.speed)
        request.set(JAVA_DOUBLE, 8, shot.gravity)
        request.set(JAVA_DOUBLE, 16, shot.drag)
        request.set(JAVA_BYTE, 24, if (shot.slowsFirst) 1 else 0)
        request.setVector(32, stance.eye)
        request.setVector(56, stance.step)
        request.setVector(80, stance.movement)
        request.set(JAVA_INT, 104, target)
        request.set(JAVA_INT, 108, delay)
        request.set(JAVA_BYTE, 112, clearance.ordinal.toByte())
    }

    private fun write(from: Mixture?): MemorySegment {
        if (from == null) return MemorySegment.NULL
        mixture.setVector(0, from.origin)
        mixture.set(JAVA_INT, 24, from.age.coerceAtLeast(0))
        mixture.set(JAVA_INT, 28, from.staleTicks.coerceAtLeast(0))
        return mixture
    }

    private companion object {
        const val REQUEST = 120L
        const val MIXTURE = 32L
        const val AIM = 24L
        val NEW = NativeLibrary.function("ma_aim_control_new", ADDRESS, ADDRESS, JAVA_DOUBLE, ADDRESS)
        val FREE = NativeLibrary.function("ma_aim_control_free", ADDRESS)
        val TICK = NativeLibrary.function(
            "ma_aim_control_tick", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_DOUBLE,
        )
        val BLOCK_PLACED = NativeLibrary.critical("ma_aim_control_block_placed", ADDRESS, ADDRESS)
        val CLEAR = NativeLibrary.function("ma_aim_control_clear", ADDRESS)
        val EXPECT = NativeLibrary.function("ma_aim_control_expect", ADDRESS, ADDRESS, JAVA_INT, JAVA_DOUBLE, ADDRESS)
        val AIM_AT = NativeLibrary.function("ma_aim_control_aim", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        val SHOULD_SHOOT = NativeLibrary.function(
            "ma_aim_control_should_shoot", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_FLOAT, JAVA_FLOAT, JAVA_INT,
        )
        val IS_STEADY = NativeLibrary.function(
            "ma_aim_control_is_steady", ADDRESS, ADDRESS, ADDRESS, JAVA_FLOAT, JAVA_FLOAT, JAVA_INT,
        )
    }
}
