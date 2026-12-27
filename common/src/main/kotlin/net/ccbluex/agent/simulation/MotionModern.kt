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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.fastCos
import net.ccbluex.agent.math.fastSin
import net.ccbluex.agent.math.toRadians
import net.ccbluex.agent.simulation.PlayerMotion.Companion.AIR_SPEED
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.JUMP_DELAY
import net.ccbluex.agent.simulation.PlayerMotion.Companion.PLAIN_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_AIR_SPEED
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_JUMP_BOOST
import net.ccbluex.agent.simulation.PlayerMotion.Companion.STEP_HEIGHT
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.LivingEntity.Companion.MIN_MOVEMENT_DISTANCE
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

private const val GROUND_FACTOR = 0.21600002f
private const val SNEAK_SPEED = 0.3f
private const val MIN_HORIZONTAL_SQR = 9.0E-6
private const val MIN_COLLISION_SQR = 1.0E-5f
private const val MINOR_COLLISION_ANGLE = 0.13962634f

private val DIAGONAL_INPUT: Double = run {
    val length = sqrt(2f)
    val base = 1f / length * INPUT_FRICTION
    val stretched = minOf(INPUT_FRICTION * Mth.sqrt(2f), 1f) / INPUT_FRICTION
    val v = (base * stretched).toDouble()
    val lenSqr = v * v * 2.0
    if (lenSqr > 1.0) v / sqrt(lenSqr) else v
}

/**
 * One modern 26.3 tick: crouch slowdown lags by one tick, then sprint, jump, and travel apply.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.tickModern(
    yRot: Float,
    forward: Int,
    strafe: Int,
    jump: Boolean,
    sprint: Boolean,
    sneak: Boolean,
) {
    if (jumpDelay > 0) {
        jumpDelay--
    }
    if (Mth.lengthSquared(deltaX, deltaZ) < MIN_HORIZONTAL_SQR) {
        deltaX = 0.0
        deltaZ = 0.0
    }
    if (abs(deltaY) < MIN_MOVEMENT_DISTANCE) {
        deltaY = 0.0
    }

    val slow = crouching
    crouching = sneak
    sneaking = sneak
    isSprinting = sprint && forward > 0 && !horizontalCollision && (isSprinting || !slow)

    if (!jump) {
        jumpDelay = 0
    } else if (onGround && jumpDelay == 0) {
        jumpFromGround(yRot)
        jumpDelay = JUMP_DELAY
    }

    travel(yRot, forward, strafe, jump, if (slow) INPUT_FRICTION * SNEAK_SPEED else INPUT_FRICTION)
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.jumpFromGround(yRot: Float) {
    deltaY = maxOf((traits.jumpStrength * jumpFactor() + traits.jumpBoostPower).toDouble(), deltaY)
    if (isSprinting) {
        val angle = yRot.toRadians()
        deltaX += -angle.fastSin().toDouble() * SPRINT_JUMP_BOOST
        deltaZ += angle.fastCos().toDouble() * SPRINT_JUMP_BOOST
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.travel(yRot: Float, forward: Int, strafe: Int, jump: Boolean, inputScale: Float) {
    val blockFriction = when {
        !onGround -> 1f
        isAmongPlain -> PLAIN_FRICTION
        else -> movementBlock().friction
    }
    val walkingSpeed = if (isSprinting) traits.walkingSpeed * SPRINT_FACTOR else traits.walkingSpeed
    val speed = when {
        !onGround -> if (isSprinting) SPRINT_AIR_SPEED else AIR_SPEED
        blockFriction > PLAIN_FRICTION ->
            walkingSpeed * (GROUND_FACTOR / (blockFriction * blockFriction * blockFriction))
        else -> walkingSpeed
    }
    accelerate(yRot, forward, strafe, speed, inputScale)
    handleOnClimbable()
    val fromX = x
    val fromZ = z
    move(deltaX, deltaY, deltaZ)
    if ((horizontalCollision || jump) && !isAmongPlain && onClimbable()) {
        deltaY = CLIMB_UP_SPEED
    }
    horizontalCollision = horizontalCollision && !isCollisionMinor(yRot, forward, strafe, x - fromX, z - fromZ)

    val friction = (blockFriction * BASE_HORIZONTAL_AIR_DRAG).toDouble()
    deltaX *= friction
    deltaY = (deltaY - DEFAULT_BASE_GRAVITY) * BASE_VERTICAL_AIR_DRAG
    deltaZ *= friction
    if (onGround) {
        stepOn()
    }
}

/**
 * LocalPlayer.modifyInput and Entity.getInputVector: the keys stretched to the unit square and turned by [yRot].
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.accelerate(yRot: Float, forward: Int, strafe: Int, speed: Float, inputScale: Float) {
    if (forward == 0 && strafe == 0) {
        return
    }
    val vectorX: Double
    val vectorZ: Double
    if (inputScale == INPUT_FRICTION && forward == 1 && strafe in -1..1) {
        if (strafe == 0) {
            vectorX = 0.0
            vectorZ = INPUT_FRICTION.toDouble() * speed
        } else {
            vectorX = strafe * DIAGONAL_INPUT * speed
            vectorZ = DIAGONAL_INPUT * speed
        }
    } else {
        val length = sqrt((strafe * strafe + forward * forward).toFloat())
        var inputX = strafe / length * inputScale
        var inputZ = forward / length * inputScale
        val absX = abs(inputX)
        val absZ = abs(inputZ)
        val tan = if (absZ > absX) absX / absZ else absZ / absX
        val stretched = minOf(inputScale * Mth.sqrt(1f + tan * tan), 1f) / inputScale
        inputX *= stretched
        inputZ *= stretched
        var vx = inputX.toDouble()
        var vz = inputZ.toDouble()
        val lengthSqr = Mth.lengthSquared(vx, vz)
        if (lengthSqr > 1.0) {
            val vectorLength = sqrt(lengthSqr)
            vx /= vectorLength
            vz /= vectorLength
        }
        vectorX = vx * speed
        vectorZ = vz * speed
    }

    val angle = yRot.toRadians()
    val sin = angle.fastSin()
    val cos = angle.fastCos()
    deltaX += vectorX * cos - vectorZ * sin
    deltaZ += vectorZ * cos + vectorX * sin
}

/**
 * LocalPlayer.isHorizontalCollisionMinor: whether a player at a wall still moves about the way it pushes, by [movedX]
 * and [movedZ]. It goes on sprinting then.
 *
 * @agent claude-opus-5-6
 */
private fun isCollisionMinor(yRot: Float, forward: Int, strafe: Int, movedX: Double, movedZ: Double): Boolean {
    val sin = yRot.toRadians().fastSin().toDouble()
    val cos = yRot.toRadians().fastCos().toDouble()
    val pushX = strafe * cos - forward * sin
    val pushZ = forward * cos + strafe * sin
    val pushSqr = Mth.lengthSquared(pushX, pushZ)
    val movedSqr = Mth.lengthSquared(movedX, movedZ)
    if (pushSqr < MIN_COLLISION_SQR || movedSqr < MIN_COLLISION_SQR) {
        return false
    }
    return acos((pushX * movedX + pushZ * movedZ) / sqrt(pushSqr * movedSqr)) < MINOR_COLLISION_ANGLE
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.move(wantedX: Double, dy: Double, wantedZ: Double) {
    var dx = wantedX
    var dz = wantedZ
    if (sneaking && dy <= 0.0 && isAboveGround()) {
        edge.backOff(this, dx, dz)
        dx = edge.x
        dz = edge.z
    }
    collide(dx, dy, dz)
    val movedX = colliders.movedX
    val movedY = colliders.movedY
    val movedZ = colliders.movedZ
    if (peakY > y && passedClimbable(movedX, movedY, movedZ)) {
        peakY = y
    }
    x += movedX
    y += movedY
    z += movedZ

    val xCollision = !Mth.equal(dx, movedX)
    val zCollision = !Mth.equal(dz, movedZ)
    val verticalCollision = dy != movedY
    val wasOnGround = onGround
    horizontalCollision = xCollision || zCollision
    onGround = verticalCollision && dy < 0.0
    if (onGround || wasOnGround) {
        updateSupport(movedX, movedZ)
    }

    if (xCollision) {
        deltaX = 0.0
    }
    if (zCollision) {
        deltaZ = 0.0
    }
    if (verticalCollision) {
        deltaY = bounce(movedY)
    }

    if (onGround) {
        if (!wasOnGround) {
            landingFall = (peakY - y) * fallScale()
        }
        peakY = y
    } else {
        peakY = maxOf(peakY, y)
    }

    val speedFactor = speedFactor()
    deltaX *= speedFactor
    deltaZ *= speedFactor
}

/**
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
private fun PlayerMotion.isAboveGround(): Boolean {
    val fallen = peakY - y
    return onGround || fallen < STEP_HEIGHT && !canFall(0.0, 0.0, STEP_HEIGHT - fallen)
}
