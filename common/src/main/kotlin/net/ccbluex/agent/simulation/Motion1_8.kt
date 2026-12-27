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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion.Companion.AIR_SPEED
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HEIGHT
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.JUMP_DELAY
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_JUMP_BOOST
import net.ccbluex.agent.simulation.PlayerMotion.Companion.STEP_HEIGHT
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import kotlin.math.abs
import kotlin.math.sqrt

private const val X = 0
private const val Y = 1
private const val Z = 2

private const val SNEAK_INPUT = 0.3f
private const val MIN_MOTION = 0.005

private const val SPRINT_MODIFIER = 0.30000001192092896

/**
 * One 1.8 tick: the keys as a 1.8 client sends them, then the server's aiStep.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.tick1_8(
    yRot: Float,
    forward: Int,
    strafe: Int,
    jump: Boolean,
    sprint: Boolean,
    sneak: Boolean,
) {
    if (jumpDelay > 0) jumpDelay--
    if (abs(deltaX) < MIN_MOTION) deltaX = 0.0
    if (abs(deltaY) < MIN_MOTION) deltaY = 0.0
    if (abs(deltaZ) < MIN_MOTION) deltaZ = 0.0

    sneaking = sneak
    crouching = sneak
    isSprinting = sprint && forward > 0 && !sneak && !horizontalCollision

    if (!jump) {
        jumpDelay = 0
    } else if (onGround && jumpDelay == 0) {
        jump1_8(yRot)
        jumpDelay = JUMP_DELAY
    }

    var moveStrafe = strafe.toFloat()
    var moveForward = forward.toFloat()
    if (sneak) {
        moveStrafe *= SNEAK_INPUT
        moveForward *= SNEAK_INPUT
    }
    travel1_8(yRot, moveStrafe * INPUT_FRICTION, moveForward * INPUT_FRICTION)
    airSprint = isSprinting
}

/**
 * EntityLiving.bF (jump)
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.jump1_8(yRot: Float) {
    deltaY = traits.jumpStrength.toDouble() + traits.jumpBoostPower
    if (isSprinting) {
        val angle = yRot * Mth.DEG_TO_RAD
        deltaX -= Mth.sin1_8(angle) * SPRINT_JUMP_BOOST
        deltaZ += Mth.cos1_8(angle) * SPRINT_JUMP_BOOST
    }
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.travel1_8(yRot: Float, strafe: Float, forward: Float) {
    val friction = if (onGround) frictionBelow() * BASE_HORIZONTAL_AIR_DRAG else BASE_HORIZONTAL_AIR_DRAG
    val speed = if (onGround) {
        val walking = if (isSprinting) {
            (traits.walkingSpeed * (1.0 + SPRINT_MODIFIER)).toFloat()
        } else {
            traits.walkingSpeed
        }
        walking * (0.16277136f / (friction * friction * friction))
    } else if (airSprint) {
        (AIR_SPEED + AIR_SPEED * 0.3).toFloat()
    } else {
        AIR_SPEED
    }
    accelerate1_8(yRot, strafe, forward, speed)
    move1_8(deltaX, deltaY, deltaZ)
    deltaY -= DEFAULT_BASE_GRAVITY
    deltaY *= BASE_VERTICAL_AIR_DRAG
    deltaX *= friction
    deltaZ *= friction
}

/**
 * The slipperiness of the block under the centre, as 1.8 picks it: at `floor(minY) - 1`.
 */
private fun PlayerMotion.frictionBelow(): Float =
    terrain.state(Mth.floor(x), Mth.floor(y) - 1, Mth.floor(z)).block.friction

/**
 * Entity.a(float, float, float) (moveFlying)
 */
private fun PlayerMotion.accelerate1_8(yRot: Float, strafe: Float, forward: Float, speed: Float) {
    var length = strafe * strafe + forward * forward
    if (length < 1.0E-4f) return
    length = Mth.sqrt(length)
    if (length < 1f) length = 1f
    length = speed / length
    val scaledStrafe = strafe * length
    val scaledForward = forward * length
    val angle = yRot * Mth.PI / 180f
    val sin = Mth.sin1_8(angle)
    val cos = Mth.cos1_8(angle)
    deltaX += (scaledStrafe * cos - scaledForward * sin).toDouble()
    deltaZ += (scaledForward * cos + scaledStrafe * sin).toDouble()
}

private fun PlayerMotion.box() = AABB(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH)

/**
 * Entity.move as Spigot 1.8.8 runs it: block effects first, then the sneak edge, Y X Z collisions and the step up.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.move1_8(wantedX: Double, wantedY: Double, wantedZ: Double) {
    var dx = wantedX
    var dy = wantedY
    var dz = wantedZ
    var box = box()
    if (touchBlocks(box)) {
        dx *= 0.25
        dy *= 0.05f
        dz *= 0.25
        deltaX = 0.0
        deltaY = 0.0
        deltaZ = 0.0
    }
    if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
        horizontalCollision = false
        onGround = false
        updateSupport(0.0, 0.0)
        peakY = maxOf(peakY, y)
        return
    }

    val startX = x
    val startZ = z
    val isEdging = onGround && sneaking
    if (isEdging) {
        edgeBackOff1_8(box, dx, dz)
        dx = edge.x
        dz = edge.z
    }
    val wantX = dx
    val wantY = dy
    val wantZ = dz

    val start = box
    colliders.collect(box.expandTowards(dx, dy, dz))
    dy = colliders.offset(Y, box, dy)
    box = box.move(0.0, dy, 0.0)
    val grounded = onGround || wantY != dy && wantY < 0.0
    dx = colliders.offset(X, box, dx)
    box = box.move(dx, 0.0, 0.0)
    dz = colliders.offset(Z, box, dz)
    box = box.move(0.0, 0.0, dz)

    var movedDelta = Vec3(dx, dy, dz)
    if (grounded && (wantX != dx || wantZ != dz)) {
        val stepped = stepUp1_8(start, box, movedDelta, Vec3(wantX, wantY, wantZ))
        box = stepped.box
        movedDelta = stepped.delta
    }

    finishMove1_8(box, movedDelta, Vec3(wantX, wantY, wantZ))
    if (!isEdging) stepEffects(startX, startZ, landedOn())
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.edgeBackOff1_8(box: AABB, initialX: Double, initialZ: Double) {
    var dx = initialX
    var dz = initialZ
    while (dx != 0.0 && isFree(box.move(dx, -1.0, 0.0))) dx = EdgeBackOff.shortened(dx)
    while (dz != 0.0 && isFree(box.move(0.0, -1.0, dz))) dz = EdgeBackOff.shortened(dz)
    while (dx != 0.0 && dz != 0.0 && isFree(box.move(dx, -1.0, dz))) {
        dx = EdgeBackOff.shortened(dx)
        dz = EdgeBackOff.shortened(dz)
    }
    edge.x = dx
    edge.z = dz
}

private class StepResult(val box: AABB, val delta: Vec3)

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.stepUp1_8(start: AABB, moved: AABB, movedDelta: Vec3, wanted: Vec3): StepResult {
    val step = STEP_HEIGHT.toDouble()
    colliders.collect(start.expandTowards(wanted.x, step, wanted.z))
    val wideUp = colliders.offset(Y, start.expandTowards(wanted.x, 0.0, wanted.z), step)
    val wideBox = start.move(0.0, wideUp, 0.0)
    val wideX = colliders.offset(X, wideBox, wanted.x)
    val wideZ = colliders.offset(Z, wideBox.move(wideX, 0.0, 0.0), wanted.z)

    val narrowUp = colliders.offset(Y, start, step)
    val narrowBox = start.move(0.0, narrowUp, 0.0)
    val narrowX = colliders.offset(X, narrowBox, wanted.x)
    val narrowZ = colliders.offset(Z, narrowBox.move(narrowX, 0.0, 0.0), wanted.z)

    val stepX: Double
    val stepZ: Double
    val down: Double
    val horizontalBox: AABB
    if (wideX * wideX + wideZ * wideZ > narrowX * narrowX + narrowZ * narrowZ) {
        stepX = wideX
        stepZ = wideZ
        down = -wideUp
        horizontalBox = wideBox.move(wideX, 0.0, wideZ)
    } else {
        stepX = narrowX
        stepZ = narrowZ
        down = -narrowUp
        horizontalBox = narrowBox.move(narrowX, 0.0, narrowZ)
    }
    val finalDown = colliders.offset(Y, horizontalBox, down)
    val stepped = horizontalBox.move(0.0, finalDown, 0.0)
    val isStepFarther = movedDelta.x * movedDelta.x + movedDelta.z * movedDelta.z < stepX * stepX + stepZ * stepZ
    return if (isStepFarther) StepResult(stepped, Vec3(stepX, finalDown, stepZ)) else StepResult(moved, movedDelta)
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.finishMove1_8(box: AABB, moved: Vec3, wanted: Vec3) {
    x = (box.minX + box.maxX) / 2.0
    y = box.minY
    z = (box.minZ + box.maxZ) / 2.0
    horizontalCollision = wanted.x != moved.x || wanted.z != moved.z
    val vertical = wanted.y != moved.y
    val wasOnGround = onGround
    onGround = vertical && wanted.y < 0.0
    updateSupport(moved.x, moved.z)
    val landed = landedOn()
    updateGroundHeight1_8(wasOnGround, landed)
    if (wanted.x != moved.x) deltaX = 0.0
    if (wanted.z != moved.z) deltaZ = 0.0
    if (vertical) {
        val bounce = landed.`is`(BlockKind.SLIME) && !sneaking && deltaY < 0.0
        deltaY = if (bounce) -deltaY else 0.0
    }
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.updateGroundHeight1_8(wasOnGround: Boolean, landed: Block) {
    if (!onGround) {
        peakY = maxOf(peakY, y)
        return
    }
    if (!wasOnGround) {
        landingFall = if (landed.`is`(BlockKind.SLIME) && !sneaking) 0.0 else peakY - y
    }
    peakY = y
}

/**
 * World.getCubes(...).isEmpty() for blocks only.
 */
private fun PlayerMotion.isFree(box: AABB): Boolean {
    for (bx in Mth.floor(box.minX) until Mth.floor(box.maxX + 1.0)) {
        for (bz in Mth.floor(box.minZ) until Mth.floor(box.maxZ + 1.0)) {
            for (by in Mth.floor(box.minY) - 1 until Mth.floor(box.maxY + 1.0)) {
                if (colliders.intersects(bx, by, bz, box)) return false
            }
        }
    }
    return true
}

/**
 * Entity.checkBlockCollisions over the box shrunk by 0.001: soul sand scales the motion once per block, and whether
 * a cobweb is among the blocks.
 */
private fun PlayerMotion.touchBlocks(box: AABB): Boolean {
    var web = false
    for (bx in Mth.floor(box.minX + 0.001)..Mth.floor(box.maxX - 0.001)) {
        for (by in Mth.floor(box.minY + 0.001)..Mth.floor(box.maxY - 0.001)) {
            for (bz in Mth.floor(box.minZ + 0.001)..Mth.floor(box.maxZ - 0.001)) {
                val block = terrain.state(bx, by, bz).block
                if (block === Blocks.COBWEB) web = true
                if (block.speedFactor != 1f) {
                    deltaX *= block.speedFactor.toDouble()
                    deltaZ *= block.speedFactor.toDouble()
                }
            }
        }
    }
    return web
}

/**
 * The block Entity.move hands to the landing and step effects: 0.2 under the feet, or a fence, wall or gate below
 * that air.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.landedOn(): Block {
    val bx = Mth.floor(x)
    val by = Mth.floor(y - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2)
    val bz = Mth.floor(z)
    val state = terrain.state(bx, by, bz)
    if (!state.isAir) return state.block
    val below = terrain.state(bx, by - 1, bz).block
    return if (below.`is`(BlockKind.FENCE) || below.`is`(BlockKind.WALL) || below.`is`(BlockKind.FENCE_GATE)) {
        below
    } else {
        state.block
    }
}

/**
 * Block.a(World, BlockPosition, Entity) at every step sound: slime slows the walk when the motion is low.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.stepEffects(startX: Double, startZ: Double, block: Block) {
    val movedX = x - startX
    val movedZ = z - startZ
    walked = (walked + sqrt(movedX * movedX + movedZ * movedZ).toFloat() * 0.6).toFloat()
    if (walked <= nextStep || block === Blocks.AIR || block === Blocks.VOID_AIR) return
    nextStep = walked.toInt() + 1
    if (block.`is`(BlockKind.SLIME) && abs(deltaY) < 0.1 && !sneaking) {
        val scale = 0.4 + abs(deltaY) * 0.2
        deltaX *= scale
        deltaZ *= scale
    }
}
