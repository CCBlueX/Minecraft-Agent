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
internal const val MIN_HORIZONTAL_SQR = 9.0E-6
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
    val pre = surroundings()
    if (pre.hasFluid || isInWater || eyeInWater || wasEyeInWater || isSwimming) {
        updateWater()
    }
    val slow = crouching || (swimmingPose && !isInWater)
    crouching = !isSwimming && sneak
    sneaking = sneak
    updateSprintState(forward, sprint, sneak, slow)
    if (isInWater && sneak) deltaY -= WATER_VERTICAL_IMPULSE
    if (jumpDelay > 0) jumpDelay--
    clampSmallVelocity()
    applyModernJump(yRot, jump, pre)
    if (isSwimming) deltaY -= deltaY * SWIM_VERTICAL_PULL
    if (isInWater) {
        travelInWater(yRot, forward, strafe, jump, slow)
    } else {
        travel(yRot = yRot, forward = forward, strafe = strafe, jump = jump, slow = slow, pre = pre)
    }
    swimmingPose = isSwimming
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.updateSprintState(forward: Int, sprint: Boolean, sneak: Boolean, slow: Boolean) {
    val canStartSprint = sprint && !isSprinting && forward > 0 && !isInShallowWater
    if (canStartSprint && (isUnderWater || !slow)) isSprinting = true
    if (!isSprinting) return
    val stop = if (isSwimming) {
        !isInWater || (forward <= 0 && !onGround && !sneak)
    } else {
        !sprint || isInShallowWater || forward <= 0 || horizontalCollision
    }
    if (stop) isSprinting = false
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.clampSmallVelocity() {
    if (Mth.lengthSquared(deltaX, deltaZ) < MIN_HORIZONTAL_SQR) {
        deltaX = 0.0
        deltaZ = 0.0
    }
    if (abs(deltaY) < MIN_MOVEMENT_DISTANCE) deltaY = 0.0
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.applyModernJump(yRot: Float, jump: Boolean, pre: Surroundings) {
    val swimUp = isInWater && waterHeight > 0.0 && (!onGround || waterHeight > FLUID_JUMP_THRESHOLD)
    when {
        !jump -> jumpDelay = 0
        swimUp -> deltaY += WATER_VERTICAL_IMPULSE
        onGround && jumpDelay == 0 -> {
            jumpFromGround(yRot, pre)
            jumpDelay = JUMP_DELAY
        }
    }
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.jumpFromGround(yRot: Float, pre: Surroundings) {
    deltaY = maxOf((traits.jumpStrength * jumpFactor(pre) + traits.jumpBoostPower).toDouble(), deltaY)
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
private fun PlayerMotion.travel(
    yRot: Float,
    forward: Int,
    strafe: Int,
    jump: Boolean,
    slow: Boolean,
    pre: Surroundings,
) {
    val blockFriction = when {
        !onGround -> 1f
        isPlainIn(pre) -> PLAIN_FRICTION
        else -> movementBlock().friction
    }
    val walkingSpeed = if (isSprinting) traits.sprintingSpeed else traits.walkingSpeed
    val speed = when {
        onGround -> frictionInfluencedSpeed(walkingSpeed, blockFriction)
        isSprinting -> SPRINT_AIR_SPEED
        else -> AIR_SPEED
    }
    accelerate(yRot, forward, strafe, speed, slow)
    handleOnClimbable(pre)
    val fromX = x
    val fromY = y
    val fromZ = z
    val xFirst = abs(deltaX) >= abs(deltaZ)
    val post = move(deltaX, deltaY, deltaZ)
    if ((horizontalCollision || jump) && !post.isPlain && onClimbable()) {
        deltaY = CLIMB_UP_SPEED
    }
    horizontalCollision = horizontalCollision && !isCollisionMinor(yRot, forward, strafe, x - fromX, z - fromZ)

    val friction = (blockFriction * BASE_HORIZONTAL_AIR_DRAG).toDouble()
    deltaX *= friction
    deltaY = (deltaY - DEFAULT_BASE_GRAVITY) * BASE_VERTICAL_AIR_DRAG
    deltaZ *= friction
    if (onGround) {
        stepOn(post)
    }
    if (pre.hasFluid || post.hasFluid || isInWater) {
        applyBubbleColumn(fromX = fromX, fromY = fromY, fromZ = fromZ, xFirst = xFirst)
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun frictionInfluencedSpeed(speed: Float, blockFriction: Float): Float =
    if (blockFriction > PLAIN_FRICTION) {
        speed * (GROUND_FACTOR / (blockFriction * blockFriction * blockFriction))
    } else {
        speed
    }

/**
 * LivingEntity.travelInWater: water acceleration, movement, water drag, subtle gravity, ledge-out boost, and bubble
 * column effects.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.travelInWater(yRot: Float, forward: Int, strafe: Int, jump: Boolean, slow: Boolean) {
    val isFalling = deltaY <= 0.0
    val oldY = y
    val slowDown = (if (isSprinting) WATER_SPRINT_SLOWDOWN else WATER_SLOWDOWN).toDouble()
    accelerate(yRot, forward, strafe, AIR_SPEED, slow)
    val fromX = x
    val fromY = y
    val fromZ = z
    val xFirst = abs(deltaX) >= abs(deltaZ)
    val post = move(deltaX, deltaY, deltaZ)
    if (horizontalCollision && !isPlainIn(post) && onClimbable()) {
        deltaY = CLIMB_UP_SPEED
    }
    deltaX *= slowDown
    deltaY *= WATER_SLOWDOWN.toDouble()
    deltaZ *= slowDown
    deltaY = fluidFallingDeltaY(deltaY, isFalling, isSprinting)
    if ((jump || isSwimming) && horizontalCollision &&
        isFreeForFluidJump(deltaX, deltaY + WATER_OUT_LIFT - y + oldY, deltaZ)
    ) {
        deltaY = WATER_OUT_JUMP
    }
    horizontalCollision = horizontalCollision && !isCollisionMinor(yRot, forward, strafe, x - fromX, z - fromZ)
    if (onGround) {
        stepOn(post)
    }
    applyBubbleColumn(fromX = fromX, fromY = fromY, fromZ = fromZ, xFirst = xFirst)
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

/**
 * @agent claude-opus-5-6
 */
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
private fun PlayerMotion.move(wantedX: Double, dy: Double, wantedZ: Double): Surroundings {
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
    val moved = Mth.square(movedX) + Mth.square(movedY) + Mth.square(movedZ)
    if (moved > 1.0E-7 || Mth.square(dx) + Mth.square(dy) + Mth.square(dz) - moved < 1.0E-7) {
        x += movedX
        y += movedY
        z += movedZ
    }

    val xCollision = !Mth.equal(dx, movedX)
    val zCollision = !Mth.equal(dz, movedZ)
    val verticalCollision = dy != movedY
    val wasOnGround = onGround
    horizontalCollision = xCollision || zCollision
    onGround = verticalCollision && dy < 0.0
    if (onGround || wasOnGround) {
        updateSupport(movedX, movedZ)
    }
    val post = surroundings()

    if (xCollision) {
        deltaX = 0.0
    }
    if (zCollision) {
        deltaZ = 0.0
    }
    if (verticalCollision) {
        deltaY = bounce(movedY, post)
    }

    updateFallState(wasOnGround, post)

    val speedFactor = speedFactor(post)
    deltaX *= speedFactor
    deltaZ *= speedFactor
    return post
}

/**
 * Water breaks a fall in the tick the player gets into it, before it is in the water for anything else.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.updateFallState(wasOnGround: Boolean, post: Surroundings) {
    val touchesWater = isInWater || post.hasFluid && probeWaterHeight() > 0.0
    if (onGround) {
        if (!wasOnGround) landingFall = if (touchesWater) 0.0 else (peakY - y) * fallScale(post)
        peakY = y
    } else {
        peakY = if (touchesWater) y else maxOf(peakY, y)
    }
}

/**
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
private fun PlayerMotion.isAboveGround(): Boolean {
    val fallen = peakY - y
    return onGround || fallen < STEP_HEIGHT && !canFall(0.0, 0.0, STEP_HEIGHT - fallen)
}
