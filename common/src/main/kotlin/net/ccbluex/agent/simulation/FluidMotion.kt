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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.world.TagKey
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.FluidState
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.LivingEntity.Companion.MIN_MOVEMENT_DISTANCE
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs

internal const val FLUID_JUMP_THRESHOLD = 0.4
internal const val WATER_VERTICAL_IMPULSE = 0.04f.toDouble()
internal const val WATER_SLOWDOWN = 0.8f

private const val FLUID_MARGIN = 0.001
private const val MIN_FLOW = 1.0E-5f.toDouble()
private const val MIN_FLOW_IMPULSE = 0.0045000000000000005
private val BLOCKS_FLUID_FLOW = TagKey.of<Block>("blocks_fluid_flow")
private val ICE = Block.of("ice")
private val FROSTED_ICE = Block.of("frosted_ice")
private const val EYE_SWIMMING = 0.4f

/**
 * How deep a player is in the water around it, whether its eyes are, and how the water moves it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class WaterScan(private val terrain: BlockGrid) {
    private var flow = Vec3.ZERO
    private var flowCount = 0
    var height = 0.0
        private set
    var eyeInWater = false
        private set

    /**
     * How all the blocks push a player.
     */
    private val impulse: Vec3
        get() = if (flowCount == 0 || flow.lengthSqr() < MIN_FLOW) {
            Vec3.ZERO
        } else {
            flow.scale(1.0 / flowCount).scale(0.014)
        }

    fun scanCell(motion: PlayerMotion, bx: Int, by: Int, bz: Int, minY: Double, eyeY: Double) {
        val fluid = terrain.state(bx, by, bz).fluidState
        if (!fluid.type.isSame(Fluids.WATER)) return
        val top = waterBlockHeight(terrain = terrain, bx = bx, by = by, bz = bz, fluid = fluid)
        if (by + top < minY) return
        if (bx == Mth.floor(motion.x) && bz == Mth.floor(motion.z) && eyeY >= by &&
            eyeY <= by + waterCameraHeight(bx = bx, by = by, bz = bz, fluid = fluid, height = top)
        ) {
            eyeInWater = true
        }
        height = maxOf(height, by + top - motion.y)
        if (!isStillPool(bx, by, bz, fluid)) {
            flow = flow.add(flow(bx, by, bz, fluid).scale(if (height < FLUID_JUMP_THRESHOLD) height else 1.0))
        }
        flowCount++
    }

    /**
     * FlowingFluid.getFlow.
     */
    private fun flow(bx: Int, by: Int, bz: Int, fluid: FluidState): Vec3 {
        var x = 0.0
        var z = 0.0
        for (side in Direction.Plane.HORIZONTAL) {
            val drop = drop(bx = bx + side.stepX, by = by, bz = bz + side.stepZ, own = fluid.amount / 9f)
            x += side.stepX * drop
            z += side.stepZ * drop
        }
        val level = Vec3(x, 0.0, z).normalize()
        return if (isFallingWater(bx, by, bz, fluid)) level.add(0.0, -6.0, 0.0).normalize() else level
    }

    fun applyCurrent(motion: PlayerMotion) {
        var impulse = impulse
        if (Mth.lengthSquared(motion.deltaX + impulse.x, motion.deltaZ + impulse.z) < MIN_HORIZONTAL_SQR &&
            impulse.length() > MIN_FLOW && impulse.length() < MIN_FLOW_IMPULSE
        ) {
            impulse = impulse.normalize().scale(MIN_FLOW_IMPULSE)
        }
        motion.deltaX += impulse.x
        motion.deltaY += impulse.y
        motion.deltaZ += impulse.z
    }

    private fun waterCameraHeight(bx: Int, by: Int, bz: Int, fluid: FluidState, height: Double): Double {
        if (!fluid.isSource) return height
        val aboveShape = terrain.shape(bx, by + 1, bz)
        return if (!aboveShape.isEmpty && aboveShape.min(Direction.Axis.Y) == 0.0) 1.0 else height
    }

    private fun isStillPool(bx: Int, by: Int, bz: Int, fluid: FluidState): Boolean {
        if (!fluid.isSource) return false
        return Direction.Plane.HORIZONTAL.all {
            val beside = terrain.state(bx + it.stepX, by, bz + it.stepZ).fluidState
            beside.type.isSame(Fluids.WATER) && beside.amount == 8
        }
    }

    /**
     * How much lower the water at [bx] [by] [bz] is than [own], also where it falls into the block below.
     */
    private fun drop(bx: Int, by: Int, bz: Int, own: Float): Float {
        val beside = terrain.state(bx, by, bz).fluidState
        val below = terrain.state(bx, by - 1, bz).fluidState
        return when {
            beside.type.isSame(Fluids.WATER) -> own - beside.amount / 9f
            !beside.isEmpty || terrain.state(bx, by, bz).`is`(BLOCKS_FLUID_FLOW) || !below.type.isSame(Fluids.WATER) -> 0f
            else -> own - (below.amount / 9f - 0.8888889f)
        }
    }

    private fun isFallingWater(bx: Int, by: Int, bz: Int, fluid: FluidState): Boolean {
        if (fluid.isSource || fluid.amount != 8) return false
        return Direction.Plane.HORIZONTAL.any {
            isSolidFace(bx + it.stepX, by, bz + it.stepZ, it) || isSolidFace(bx + it.stepX, by + 1, bz + it.stepZ, it)
        }
    }

    /**
     * FlowingFluid.isSolidFace
     *
     * @agent claude-opus-5-6
     */
    private fun isSolidFace(x: Int, y: Int, z: Int, direction: Direction): Boolean {
        val state = terrain.state(x, y, z)
        val isIce = state.block === ICE || state.block === FROSTED_ICE
        return !isIce && !state.fluidState.type.isSame(Fluids.WATER) && terrain.isFaceSturdy(x, y, z, direction)
    }
}

/**
 * The water the player is in, as Entity.updateFluidInteraction looks at it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun PlayerMotion.scanWater(): WaterScan {
    val minY = y + FLUID_MARGIN
    val eyeY = y + when {
        swimmingPose -> EYE_SWIMMING
        crouching -> traits.mechanics.crouchingEyeHeight
        else -> Player.DEFAULT_EYE_HEIGHT
    }
    val scan = WaterScan(terrain)
    for (bx in Mth.floor(x - HALF_WIDTH + FLUID_MARGIN)..Mth.ceil(x + HALF_WIDTH - FLUID_MARGIN) - 1) {
        for (by in Mth.floor(minY)..Mth.ceil(y + bbHeight - FLUID_MARGIN) - 1) {
            for (bz in Mth.floor(z - HALF_WIDTH + FLUID_MARGIN)..Mth.ceil(z + HALF_WIDTH - FLUID_MARGIN) - 1) {
                scan.scanCell(motion = this, bx = bx, by = by, bz = bz, minY = minY, eyeY = eyeY)
            }
        }
    }
    return scan
}

/**
 * Updates water contact, submersion, and water current pushing, matching Entity.updateFluidInteraction.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.updateFluidInteraction() {
    val scan = scanWater()
    eyeInWater = scan.eyeInWater
    waterHeight = scan.height
    isInWater = scan.height > 0.0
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
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.updateWater() {
    wasEyeInWater = eyeInWater
    updateFluidInteraction()
    isSwimming = if (isSwimming) {
        isSprinting && isInWater
    } else {
        isSprinting && eyeInWater &&
            terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z)).fluidState.type.isSame(Fluids.WATER)
    }
}

/**
 * @agent gemini-4-neon
 */
private fun waterBlockHeight(terrain: BlockGrid, bx: Int, by: Int, bz: Int, fluid: FluidState): Double =
    if (terrain.state(bx, by + 1, bz).fluidState.type.isSame(Fluids.WATER)) 1.0 else (fluid.amount / 9f).toDouble()

/**
 * How deep the player is in water where it is now, without moving it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.probeWaterHeight(): Double = scanWater().height

/**
 * Checks whether the player box shifted by ([dx], [dy], [dz]) has no block collisions and contains no fluid,
 * matching LivingEntity.jumpOutOfFluid's Entity.isFree check.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.isFreeForFluidJump(dx: Double, dy: Double, dz: Double): Boolean {
    val box = AABB(
        minX = x - HALF_WIDTH + dx, minY = y + dy, minZ = z - HALF_WIDTH + dz,
        maxX = x + HALF_WIDTH + dx, maxY = y + bbHeight + dy, maxZ = z + HALF_WIDTH + dz,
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
    val gravity = DEFAULT_BASE_GRAVITY / 16.0
    return if (isFalling && abs(deltaY - 0.005) >= MIN_MOVEMENT_DISTANCE &&
        abs(deltaY - gravity) < MIN_MOVEMENT_DISTANCE
    ) {
        -MIN_MOVEMENT_DISTANCE
    } else {
        deltaY - gravity
    }
}
