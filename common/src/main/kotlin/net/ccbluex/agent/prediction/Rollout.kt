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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Follows a player tick by tick as it goes on in one [mode], by the game's own drag and push.
 *
 * @agent claude-opus-5-6
 */
internal class Rollout(val ground: Ground, val kinematics: Kinematics, private val mode: Mode) {

    var x = kinematics.pos.x
    var y = kinematics.pos.y
    var z = kinematics.pos.z
    var vx = kinematics.momentum.delta.x
    var vy = kinematics.momentum.delta.y
    var vz = kinematics.momentum.delta.z
    var keys = if (kinematics.isBridging) kinematics.average.scale(1.0 / PACE) else kinematics.momentum.keys
    var onGround = kinematics.sample.onGround
    private var look = kinematics.look
    private val drive = minOf(1.0, kinematics.speed / 0.2)
    private val friction = kinematics.sample.friction
    private var drag = kinematics.momentum.drag

    val speed: Double get() = hypot(vx, vz)

    fun run(): Trajectory {
        settle()
        return Trajectory { tick ->
            if (tick > 0) {
                advance(tick)
            }
            Vec3(x, y, z)
        }
    }

    private fun settle() {
        if (kinematics.sample.isSlowed) {
            return
        }
        val isGrounded = ground.isGrounded(kinematics.pos)
        if (isGrounded && abs(vy) < 0.05) {
            onGround = true
            vy = 0.0
        } else if (!isGrounded && abs(vy) < 0.01 && !kinematics.sample.isSneaking && !kinematics.isSettled) {
            onGround = false
        }
    }

    private fun advance(tick: Int) {
        if (kinematics.sample.isSlowed) {
            drift()
            return
        }
        turn(tick)
        push()
        if (tick >= 2) {
            avoidDeadEnd()
        }
        if (mode.hops && onGround) {
            leap()
        }
        moveAcross()
        if (!onGround) {
            moveInAir()
        }
    }

    /**
     * The view goes on for half as far as it turned in the last ticks, slower and slower, and the keys turn with it.
     */
    private fun turn(tick: Int) {
        val turn = Math.toRadians(0.5 * kinematics.turn) * (exp(-(tick - 1) / 3.0) - exp(-tick / 3.0))
        look = look.yRot(-turn.toFloat())
        keys = keys.yRot(-turn.toFloat())
    }

    private fun push() {
        if (!kinematics.isBridging) {
            keys = mode.keysAfter(keys, look.scale(drive))
        }
        val push = Momentum.push(onGround, friction)
        vx = vx * drag + keys.x * push
        vz = vz * drag + keys.z * push
        drag = Momentum.drag(onGround, friction)
    }

    private fun drift() {
        vx *= 0.86
        vy *= 0.86
        vz *= 0.86
        if (!ground.collides(x + vx, y + vy, z + vz)) {
            x += vx
            y += vy
            z += vz
        } else {
            vx *= 0.3
            vy *= 0.3
            vz *= 0.3
        }
    }

    private fun leap() {
        jump()
        if (kinematics.sample.isSprinting && keys.dot(look) > 0.5) {
            vx += look.x * PlayerMotion.SPRINT_JUMP_BOOST
            vz += look.z * PlayerMotion.SPRINT_JUMP_BOOST
        }
    }

    fun jump() {
        vy = LivingEntity.BASE_JUMP_POWER.toDouble()
        onGround = false
    }

    fun land(height: Double) {
        y = height
        vy = 0.0
        onGround = true
    }

    /**
     * Goes along [way] from now on, and keeps a [share] of its speed.
     */
    fun turnTo(way: Vec3, share: Double) {
        val speed = speed * share
        vx = way.x * speed
        vz = way.z * speed
        keys = way.scale(keys.length())
    }

    fun brake(share: Double) {
        vx *= share
        vz *= share
    }

    private companion object {
        /**
         * How far who holds the keys all the time gets on the ground in a tick.
         */
        val PACE = Momentum.push(onGround = true, PlayerMotion.PLAIN_FRICTION) /
            (1.0 - Momentum.drag(onGround = true, PlayerMotion.PLAIN_FRICTION))
    }
}
