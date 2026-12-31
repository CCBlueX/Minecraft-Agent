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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Follows a player tick by tick as it goes on in one [mode]. Its velocity is split into a slow and a fast part, which
 * fade as [Decay] says.
 *
 * From LiquidBounce: [AutoBowMotionSteering.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionSteering.kt#L33-L309)
 */
internal class Rollout(
    val ground: Ground,
    val kinematics: Kinematics,
    val scene: Scene,
    private val mode: Mode,
) {
    private val decay = scene.decay
    private val slowShare = decay.slowShare.pow(mode.decay).coerceIn(0.0, 0.99)
    private val slowDecay = decay.slow.pow(0.65 + 0.35 * mode.decay).coerceIn(0.75, 0.998)
    private val fastDecay = decay.fast.pow(mode.decay).coerceIn(0.55, 0.96)
    private val airAcceleration = (if (kinematics.sample.isSprinting) 0.0255 else PlayerMotion.AIR_SPEED.toDouble()) *
        decay.perTick.pow(mode.decay).coerceIn(0.58, 0.998).pow(3)

    var x = kinematics.pos.x
    var y = kinematics.pos.y
    var z = kinematics.pos.z
    var vx = scene.gait.velocity.x
    var vy = kinematics.velocity.y
    var vz = scene.gait.velocity.z
    private var slowX = decay.velocity.x * slowShare
    private var slowZ = decay.velocity.z * slowShare
    private var fastX = vx - slowX
    private var fastZ = vz - slowZ
    var yRot = kinematics.sample.yRot.toDouble()
    var onGround = kinematics.sample.onGround
    private var hopCooldown = mode.hopDelay ?: 0

    /**
     * It left the bridge it was on and has room again.
     */
    var hasReachedIsland = false

    val speed: Double get() = hypot(vx, vz)

    fun run(): Trajectory {
        settle()
        return Trajectory.of { tick ->
            if (tick > 0) {
                advance(tick)
            }
            Vec3(x, y, z)
        }
    }

    /**
     * What the server says about the ground is late, so the blocks decide where they can.
     *
     * From LiquidBounce: [AutoBowMotionSteering.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionSteering.kt#L107-L120)
     */
    private fun settle() {
        val sample = kinematics.sample
        if (sample.isSlowed) {
            return
        }
        val isGrounded = ground.isGrounded(kinematics.pos)
        if (isGrounded && abs(vy) < 0.05) {
            onGround = true
            vy = 0.0
        } else if (!isGrounded && abs(vy) < 0.01 && !sample.isSneaking && kinematics.habits.recentRise >= 0.08) {
            onGround = false
        }
    }

    private fun advance(tick: Int) {
        if (kinematics.sample.isSlowed) {
            drift()
            return
        }
        steer(tick)
        slowDown(tick)
        if (scene.isChasing) {
            chase(tick)
        }
        if (tick >= 2) {
            avoidDeadEnd()
        }
        hop()
        moveAcross(tick)
        if (!onGround) {
            moveInAir()
        }
    }

    /**
     * Splits the present velocity anew into its slow and its fast part.
     */
    fun splitVelocity() {
        slowX = vx * slowShare
        slowZ = vz * slowShare
        fastX = vx - slowX
        fastZ = vz - slowZ
    }

    /**
     * Through a fluid, a ladder or a cobweb, slower every tick.
     */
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

    /**
     * Turns the way it goes towards the way it looks, which goes on turning for a moment.
     */
    private fun steer(tick: Int) {
        val speed = speed
        if (speed <= 0.04 || scene.gait.alignment <= 0.30 || scene.gait.isBridging) {
            return
        }
        yRot += kinematics.turnRate * 0.72.pow(tick) * 0.45 * mode.steering
        val heading = Math.toDegrees(atan2(-vx, vz))
        val turn = Mth.wrapDegrees((yRot - heading).toFloat()).toDouble()
        if (abs(turn) >= 85.0) {
            return
        }
        val share = minOf(0.45, 0.18 * mode.steering * (if (onGround) 1.0 else 0.22))
        val yaw = Math.toRadians(heading + turn * share)
        vx = -sin(yaw) * speed
        vz = cos(yaw) * speed
        val slowSpeed = hypot(slowX, slowZ)
        if (slowSpeed > 1.0E-4) {
            slowX = -sin(yaw) * slowSpeed
            slowZ = cos(yaw) * slowSpeed
            fastX = vx - slowX
            fastZ = vz - slowZ
        }
    }

    private fun slowDown(tick: Int) {
        if (!onGround) {
            slowDownInAir()
            return
        }
        val speed = speed
        if (tick <= 4 && speed > 0.03 && speed < scene.topSpeed) {
            val drag = PlayerMotion.PLAIN_FRICTION * LivingEntity.BASE_HORIZONTAL_AIR_DRAG
            val gain = drag + (1.0 - drag) * scene.topSpeed / speed
            vx *= gain
            vz *= gain
            slowX *= gain
            slowZ *= gain
            return
        }
        fastX *= fastDecay
        fastZ *= fastDecay
        slowX *= slowDecay
        slowZ *= slowDecay
        if (tick >= 7) {
            slowX *= mode.lateDrag
            slowZ *= mode.lateDrag
        }
        if (hasReachedIsland && tick >= 6) {
            slowX *= 0.94
            slowZ *= 0.94
        }
        vx = fastX + slowX
        vz = fastZ + slowZ
        if (scene.isDodging && tick >= 3) {
            vx += (kinematics.habits.center.x - x) * 0.06
            vz += (kinematics.habits.center.z - z) * 0.06
        }
    }

    /**
     * Air keeps nine tenths of the velocity a tick, and the keys add a little to it.
     */
    private fun slowDownInAir() {
        val speed = speed
        var gainX = 0.0
        var gainZ = 0.0
        if (speed > 0.04 && scene.gait.alignment > 0.4) {
            val yaw = Math.toRadians(yRot)
            gainX = -sin(yaw) * airAcceleration
            gainZ = cos(yaw) * airAcceleration
        } else if (speed > 0.04) {
            gainX = (vx / speed) * airAcceleration * 0.7
            gainZ = (vz / speed) * airAcceleration * 0.7
        }
        vx = vx * AIR_DRAG + gainX
        vz = vz * AIR_DRAG + gainZ
        splitVelocity()
    }

    /**
     * Pulls it to the player it fights until it is close enough to hit.
     */
    private fun chase(tick: Int) {
        val other = kinematics.nearestOther ?: return
        val ahead = minOf(12.0, tick * 0.55)
        val dx = other.pos.x + other.velocity.x * ahead - x
        val dz = other.pos.z + other.velocity.z * ahead - z
        val distance = hypot(dx, dz)
        if (distance <= 2.2) {
            return
        }
        val towardsX = dx / distance
        val towardsZ = dz / distance
        val missing = minOf(0.25, 0.065 * (distance - 2.1)) - (vx * towardsX + vz * towardsZ)
        if (missing <= 0.0) {
            return
        }
        val gain = 0.095 * (if (onGround) 1.0 else 0.55) * 0.94.pow(tick)
        val pull = minOf(0.085, missing * gain * 3.5)
        vx += towardsX * pull
        vz += towardsZ * pull
        slowX += towardsX * pull * slowShare
        slowZ += towardsZ * pull * slowShare
        fastX = vx - slowX
        fastZ = vz - slowZ
    }

    private fun hop() {
        if (canHop()) {
            jump()
            hopCooldown = 11
            if (scene.isSprintJumping) {
                val yaw = Math.toRadians(yRot)
                vx += -sin(yaw) * 0.12
                vz += cos(yaw) * 0.12
            }
        } else if (hopCooldown > 0) {
            hopCooldown--
        }
    }

    private fun canHop(): Boolean {
        val gait = scene.gait
        return mode.hopDelay != null && onGround && hopCooldown <= 0 && (speed > 0.14 || gait.isInMelee) &&
            (gait.alignment > 0.55 || gait.isInMelee || kinematics.habits.airShare > 0.20)
    }

    fun jump() {
        vy = LivingEntity.BASE_JUMP_POWER.toDouble()
        onGround = false
    }

    /**
     * Stands at [height] from now on, ready to jump again.
     */
    fun land(height: Double) {
        y = height
        vy = 0.0
        onGround = true
        hopCooldown = 0
    }

    private companion object {
        const val AIR_DRAG = LivingEntity.BASE_HORIZONTAL_AIR_DRAG.toDouble()
    }
}
