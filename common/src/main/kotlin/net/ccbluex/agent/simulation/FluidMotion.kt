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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.world.block.FluidState
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.LivingEntity.Companion.MIN_MOVEMENT_DISTANCE
import kotlin.math.abs
import kotlin.math.sqrt

internal const val FLUID_JUMP_THRESHOLD = 0.4
internal const val WATER_VERTICAL_IMPULSE = 0.04f.toDouble()
internal const val WATER_SLOWDOWN = 0.8f
internal const val WATER_SPRINT_SLOWDOWN = 0.9f
internal const val WATER_GRAVITY_DIVISOR = 16.0
internal const val WATER_OUT_JUMP = 0.3f.toDouble()
internal const val WATER_OUT_LIFT = 0.6f.toDouble()
internal const val SWIM_VERTICAL_PULL = 0.06

private const val FLUID_MARGIN = 0.001
private const val WATER_FLOW_SCALE = 0.014
private const val MIN_FLOW_SQR = 1.0E-5f.toDouble()
private const val MIN_FLOW_IMPULSE = 0.0045000000000000005
private const val FALLING_FLOW_Y = -6.0
private const val FLOW_UNIT = 8.0 / 9.0
private const val EYE_STANDING = 1.62
private const val EYE_CROUCHING = 1.27
private const val EYE_SWIMMING = 0.4

private val HORIZ_DX = intArrayOf(1, -1, 0, 0)
private val HORIZ_DZ = intArrayOf(0, 0, 1, -1)

/**
 * Accumulates water submersion, eye-in-water, and current flow across intersecting fluid cells.
 *
 * @agent gemini-4-neon
 */
private class WaterScan(private val terrain: BlockGrid) {
    var maxHeight = 0.0
    var currentHeight = 0.0
    var eyeInWater = false
    var flowX = 0.0
    var flowY = 0.0
    var flowZ = 0.0
    var flowCount = 0

    fun scanCell(motion: PlayerMotion, bx: Int, by: Int, bz: Int, minY: Double, eyeY: Double) {
        val fluid = terrain.state(bx, by, bz).fluidState
        if (!fluid.type.isSame(Fluids.WATER)) return
        val height = waterBlockHeight(terrain = terrain, bx = bx, by = by, bz = bz, fluid = fluid)
        if (by + height < minY) return
        val sub = by + height - motion.y
        if (sub > maxHeight) maxHeight = sub
        if (bx == Mth.floor(motion.x) && bz == Mth.floor(motion.z) && eyeY >= by &&
            eyeY <= by + waterCameraHeight(bx = bx, by = by, bz = bz, fluid = fluid, height = height)
        ) {
            eyeInWater = true
        }
        if (maxHeight > currentHeight) currentHeight = maxHeight
        val flowScale = if (currentHeight < FLUID_JUMP_THRESHOLD) currentHeight else 1.0
        if (!isStillPool(bx, by, bz, fluid)) {
            addCellFlow(bx = bx, by = by, bz = bz, fluid = fluid, flowScale = flowScale)
        }
        flowCount++
    }

    private fun addCellFlow(bx: Int, by: Int, bz: Int, fluid: FluidState, flowScale: Double) {
        val fx = flowDelta(bx = bx, by = by, bz = bz, fluid = fluid, dx = 1, dz = 0) -
            flowDelta(bx = bx, by = by, bz = bz, fluid = fluid, dx = -1, dz = 0)
        val fz = flowDelta(bx = bx, by = by, bz = bz, fluid = fluid, dx = 0, dz = 1) -
            flowDelta(bx = bx, by = by, bz = bz, fluid = fluid, dx = 0, dz = -1)
        val lenSqr = fx * fx + fz * fz
        var nx = if (lenSqr > 0.0) fx / sqrt(lenSqr) else 0.0
        var ny = 0.0
        var nz = if (lenSqr > 0.0) fz / sqrt(lenSqr) else 0.0
        if (isFallingWater(bx, by, bz, fluid)) {
            val total = sqrt(nx * nx + FALLING_FLOW_Y * FALLING_FLOW_Y + nz * nz)
            nx /= total
            ny = FALLING_FLOW_Y / total
            nz /= total
        }
        flowX += nx * flowScale
        flowY += ny * flowScale
        flowZ += nz * flowScale
    }

    fun applyCurrent(motion: PlayerMotion) {
        if (flowCount == 0) return
        val lenSqr = flowX * flowX + flowY * flowY + flowZ * flowZ
        if (lenSqr < MIN_FLOW_SQR) return
        val scale = WATER_FLOW_SCALE / flowCount
        var ix = flowX * scale
        var iy = flowY * scale
        var iz = flowZ * scale
        if (abs(motion.deltaX) < MIN_MOVEMENT_DISTANCE && abs(motion.deltaZ) < MIN_MOVEMENT_DISTANCE) {
            val len = sqrt(ix * ix + iy * iy + iz * iz)
            if (len > 0.0 && len < MIN_FLOW_IMPULSE) {
                val boost = MIN_FLOW_IMPULSE / len
                ix *= boost
                iy *= boost
                iz *= boost
            }
        }
        motion.deltaX += ix
        motion.deltaY += iy
        motion.deltaZ += iz
    }

    private fun waterCameraHeight(bx: Int, by: Int, bz: Int, fluid: FluidState, height: Double): Double {
        if (!fluid.isSource) return height
        val aboveShape = terrain.shape(bx, by + 1, bz)
        return if (!aboveShape.isEmpty && aboveShape.min(Direction.Axis.Y) == 0.0) 1.0 else height
    }

    private fun isStillPool(bx: Int, by: Int, bz: Int, fluid: FluidState): Boolean {
        if (!fluid.isSource) return false
        for (i in 0 until 4) {
            val nf = terrain.state(bx + HORIZ_DX[i], by, bz + HORIZ_DZ[i]).fluidState
            if (!nf.type.isSame(Fluids.WATER) || nf.amount != 8) return false
        }
        return true
    }

    private fun flowDelta(bx: Int, by: Int, bz: Int, fluid: FluidState, dx: Int, dz: Int): Double {
        val own = (fluid.amount / 9f).toDouble()
        val nx = bx + dx
        val nz = bz + dz
        val nf = terrain.state(nx, by, nz).fluidState
        if (nf.type.isSame(Fluids.WATER) && nf.amount > 0) {
            return own - (nf.amount / 9f).toDouble()
        }
        if (!nf.isEmpty) return 0.0
        if (!terrain.shape(nx, by, nz).isEmpty) return 0.0
        val below = terrain.state(nx, by - 1, nz).fluidState
        return if (below.type.isSame(Fluids.WATER) && below.amount > 0) {
            own - ((below.amount / 9f).toDouble() - FLOW_UNIT)
        } else {
            0.0
        }
    }

    private fun isFallingWater(bx: Int, by: Int, bz: Int, fluid: FluidState): Boolean {
        if (fluid.isSource || fluid.amount != 8) return false
        for (i in 0 until 4) {
            val nx = bx + HORIZ_DX[i]
            val nz = bz + HORIZ_DZ[i]
            if (!terrain.shape(nx, by, nz).isEmpty || !terrain.shape(nx, by + 1, nz).isEmpty) return true
        }
        return false
    }
}

/**
 * Updates water contact, submersion, and water current pushing, matching Entity.updateFluidInteraction.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.updateFluidInteraction() {
    val minY = y + FLUID_MARGIN
    val x0 = Mth.floor(x - HALF_WIDTH + FLUID_MARGIN)
    val y0 = Mth.floor(minY)
    val z0 = Mth.floor(z - HALF_WIDTH + FLUID_MARGIN)
    val x1 = Mth.ceil(x + HALF_WIDTH - FLUID_MARGIN) - 1
    val y1 = Mth.ceil(y + bodyHeight - FLUID_MARGIN) - 1
    val z1 = Mth.ceil(z + HALF_WIDTH - FLUID_MARGIN) - 1
    val eyeY = y + when {
        swimmingPose -> EYE_SWIMMING
        crouching -> EYE_CROUCHING
        else -> EYE_STANDING
    }
    val scan = WaterScan(terrain)
    for (bx in x0..x1) {
        for (by in y0..y1) {
            for (bz in z0..z1) {
                scan.scanCell(motion = this, bx = bx, by = by, bz = bz, minY = minY, eyeY = eyeY)
            }
        }
    }
    eyeInWater = scan.eyeInWater
    waterHeight = scan.maxHeight
    isInWater = scan.maxHeight > 0.0
    if (isInWater) {
        peakY = y
        scan.applyCurrent(this)
    }
}

/**
 * Updates water contact, submersion, water current pushing, and swimming state at the start of a modern tick,
 * matching Entity.baseTick's EntityFluidInteraction and updateSwimming.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.updateWater() {
    wasEyeInWater = eyeInWater
    updateFluidInteraction()
    isSwimming = if (isSwimming) {
        isSprinting && isInWater
    } else {
        isSprinting && isUnderWater &&
            terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z)).fluidState.type.isSame(Fluids.WATER)
    }
}

/**
 * @agent gemini-4-neon
 */
private fun waterBlockHeight(terrain: BlockGrid, bx: Int, by: Int, bz: Int, fluid: FluidState): Double =
    if (terrain.state(bx, by + 1, bz).fluidState.type.isSame(Fluids.WATER)) 1.0 else (fluid.amount / 9f).toDouble()

/**
 * Computes water height at the current position without mutating motion, used when resetting from a live player.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.probeWaterHeight(): Double {
    val minX = x - HALF_WIDTH + FLUID_MARGIN
    val maxX = x + HALF_WIDTH - FLUID_MARGIN
    val minY = y + FLUID_MARGIN
    val maxY = y + bodyHeight - FLUID_MARGIN
    val minZ = z - HALF_WIDTH + FLUID_MARGIN
    val maxZ = z + HALF_WIDTH - FLUID_MARGIN
    var maxHeight = 0.0
    for (bx in Mth.floor(minX)..Mth.ceil(maxX) - 1) {
        for (by in Mth.floor(minY)..Mth.ceil(maxY) - 1) {
            for (bz in Mth.floor(minZ)..Mth.ceil(maxZ) - 1) {
                val fluid = terrain.state(bx, by, bz).fluidState
                if (!fluid.type.isSame(Fluids.WATER)) continue
                val top = by + waterBlockHeight(terrain = terrain, bx = bx, by = by, bz = bz, fluid = fluid)
                if (top >= minY && top - y > maxHeight) maxHeight = top - y
            }
        }
    }
    return maxHeight
}

/**
 * Checks whether the player box shifted by ([dx], [dy], [dz]) has no block collisions and contains no fluid,
 * matching LivingEntity.jumpOutOfFluid's Entity.isFree check.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.isFreeForFluidJump(dx: Double, dy: Double, dz: Double): Boolean {
    val box = AABB(
        minX = x - HALF_WIDTH + dx, minY = y + dy, minZ = z - HALF_WIDTH + dz,
        maxX = x + HALF_WIDTH + dx, maxY = y + bodyHeight + dy, maxZ = z + HALF_WIDTH + dz,
    )
    return hasDryClearVolume(box) && hasNoFloorCollision(box)
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.hasDryClearVolume(box: AABB): Boolean {
    for (bx in Mth.floor(box.minX)..Mth.ceil(box.maxX) - 1) {
        for (by in Mth.floor(box.minY)..Mth.ceil(box.maxY) - 1) {
            for (bz in Mth.floor(box.minZ)..Mth.ceil(box.maxZ) - 1) {
                if (!terrain.state(bx, by, bz).fluidState.isEmpty || colliders.intersects(bx, by, bz, box)) {
                    return false
                }
            }
        }
    }
    return true
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.hasNoFloorCollision(box: AABB): Boolean {
    val floorY = Mth.floor(box.minY) - 1
    for (bx in Mth.floor(box.minX)..Mth.ceil(box.maxX) - 1) {
        for (bz in Mth.floor(box.minZ)..Mth.ceil(box.maxZ) - 1) {
            if (colliders.intersects(bx, floorY, bz, box)) return false
        }
    }
    return true
}

/**
 * LivingEntity.getFluidFallingAdjustedMovement: applies subtle water gravity while not sprinting.
 *
 * @agent gemini-4-neon
 */
internal fun fluidFallingDeltaY(deltaY: Double, isFalling: Boolean, isSprinting: Boolean): Double {
    if (isSprinting) return deltaY
    val gravity = DEFAULT_BASE_GRAVITY / WATER_GRAVITY_DIVISOR
    return if (isFalling && abs(deltaY - 0.005) >= MIN_MOVEMENT_DISTANCE &&
        abs(deltaY - gravity) < MIN_MOVEMENT_DISTANCE
    ) {
        -MIN_MOVEMENT_DISTANCE
    } else {
        deltaY - gravity
    }
}
