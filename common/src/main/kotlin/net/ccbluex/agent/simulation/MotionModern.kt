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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fastCos
import net.ccbluex.agent.math.fastSin
import net.ccbluex.agent.math.toRadians
import net.ccbluex.agent.simulation.PlayerMotion.Companion.AIR_SPEED
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.JUMP_DELAY
import net.ccbluex.agent.simulation.PlayerMotion.Companion.PLAIN_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_AIR_SPEED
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

/**
 * One modern 26.4.1 tick: crouch slowdown lags by one tick, then sprint, jump, and travel apply.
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

    travel(yRot, forward, strafe, slow)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.jumpFromGround(yRot: Float) {
    deltaY = maxOf((traits.jumpStrength * jumpFactor() + traits.jumpBoostPower).toDouble(), deltaY)
    if (isSprinting) {
        val angle = yRot.toRadians()
        deltaX += -angle.fastSin().toDouble() * 0.2
        deltaZ += angle.fastCos().toDouble() * 0.2
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.travel(yRot: Float, forward: Int, strafe: Int, slow: Boolean) {
    val blockFriction = when {
        !onGround -> 1f
        isAmongPlain -> PLAIN_FRICTION
        else -> movementBlock().friction
    }
    val walkingSpeed = if (isSprinting) traits.sprintingSpeed else traits.walkingSpeed
    val speed = when {
        !onGround -> if (isSprinting) SPRINT_AIR_SPEED else AIR_SPEED
        blockFriction > PLAIN_FRICTION ->
            walkingSpeed * (GROUND_FACTOR / (blockFriction * blockFriction * blockFriction))
        else -> walkingSpeed
    }
    accelerate(yRot, forward, strafe, speed, slow)
    val fromX = x
    val fromZ = z
    move(deltaX, deltaY, deltaZ)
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
 * Entity.moveRelative: pushes the player by [speed] where the keys point, turned by [yRot].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.accelerate(yRot: Float, forward: Int, strafe: Int, speed: Float, slow: Boolean) {
    if (forward == 0 && strafe == 0) {
        return
    }

    val push = (if (slow) SNEAKING_PUSHES else PUSHES)[(forward + 1) * 3 + strafe + 1]
    val x = push.x * speed
    val z = push.z * speed
    val angle = yRot.toRadians()
    val sin = angle.fastSin()
    val cos = angle.fastCos()
    deltaX += x * cos - z * sin
    deltaZ += z * cos + x * sin
}

private val PUSHES = pushes(1f)
private val SNEAKING_PUSHES = pushes(SNEAK_SPEED)

private fun pushes(scale: Float) = List(9) { push(it / 3 - 1, it % 3 - 1, scale) }

/**
 * LocalPlayer.modifyInput and Entity.getInputVector: the keys stretched to the unit square, in the game's order of
 * float operations.
 *
 * @agent claude-opus-5-6
 */
private fun push(forward: Int, strafe: Int, scale: Float): Vec3 {
    if (forward == 0 && strafe == 0) {
        return Vec3.ZERO
    }
    val pressed = Mth.sqrt((strafe * strafe + forward * forward).toFloat())
    val inputX = strafe / pressed * INPUT_FRICTION * scale
    val inputZ = forward / pressed * INPUT_FRICTION * scale
    val length = Mth.sqrt(inputX * inputX + inputZ * inputZ)
    val unitX = inputX * (1f / length)
    val unitZ = inputZ * (1f / length)
    val tan = minOf(abs(unitX), abs(unitZ)) / maxOf(abs(unitX), abs(unitZ))
    val stretched = minOf(length * Mth.sqrt(1f + tan * tan), 1f)
    val push = Vec3((unitX * stretched).toDouble(), 0.0, (unitZ * stretched).toDouble())
    return if (push.lengthSqr() > 1.0) push.normalize() else push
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
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.move(wantedX: Double, dy: Double, wantedZ: Double) {
    var dx = wantedX
    var dz = wantedZ
    if (sneaking && dy <= 0.0 && isAboveGround()) {
        edge.backOff(this, dx, dz)
        dx = edge.x
        dz = edge.z
    }
    val movement = collide(dx, dy, dz)
    val moved = movement.lengthSqr()
    if (moved > 1.0E-7 || Mth.square(dx) + Mth.square(dy) + Mth.square(dz) - moved < 1.0E-7) {
        x += movement.x
        y += movement.y
        z += movement.z
    }

    val xCollision = !Mth.equal(dx, movement.x)
    val zCollision = !Mth.equal(dz, movement.z)
    val verticalCollision = dy != movement.y
    val wasOnGround = onGround
    horizontalCollision = xCollision || zCollision
    onGround = verticalCollision && dy < 0.0
    updateSupport(movement)

    if (xCollision) {
        deltaX = 0.0
    }
    if (zCollision) {
        deltaZ = 0.0
    }
    if (verticalCollision) {
        deltaY = bounce(movement.y)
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
