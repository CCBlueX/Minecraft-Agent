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
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.simulation.PlayerMotion.Companion.STEP_HEIGHT
import net.ccbluex.agent.world.block.Shapes.EPSILON

private const val STEP_PROBE = 1.0E-5
private const val EDGE_INSET = 1.0E-7

/**
 * Entity.collide: the movement the blocks in the way leave, stepping up ledges of up to [STEP_HEIGHT], written into
 * [BlockColliders.movedX], [BlockColliders.movedY] and [BlockColliders.movedZ].
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L477-L504)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.collide(dx: Double, dy: Double, dz: Double) {
    var directX = dx
    var directY = dy
    var directZ = dz
    if (dx * dx + dy * dy + dz * dz != 0.0) {
        collideDirect(dx, dy, dz)
        directX = colliders.movedX
        directY = colliders.movedY
        directZ = colliders.movedZ
    } else {
        colliders.movedX = 0.0
        colliders.movedY = 0.0
        colliders.movedZ = 0.0
    }
    val lands = dy != directY && dy < 0.0
    if (!(lands || onGround) || dx == directX && dz == directZ) {
        return
    }

    stepUp(
        dx = dx,
        dz = dz,
        box = boundingBox,
        directX = directX,
        directY = directY,
        directZ = directZ,
        lands = lands,
    )
}

/**
 * Collides the box directly against full-cube bitmasks when every solid block in range is a unit cube, falling back to
 * [BlockColliders.collect] + [BlockColliders.collide] otherwise.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.collideDirect(dx: Double, dy: Double, dz: Double) {
    val minX = x - HALF_WIDTH
    val minY = y
    val minZ = z - HALF_WIDTH
    val maxX = x + HALF_WIDTH
    val maxY = y + bbHeight
    val maxZ = z + HALF_WIDTH
    val cMinX = minOf(minX, minX + dx)
    val cMinY = minOf(minY, minY + dy)
    val cMinZ = minOf(minZ, minZ + dz)
    val cMaxX = maxOf(maxX, maxX + dx)
    val cMaxY = maxOf(maxY, maxY + dy)
    val cMaxZ = maxOf(maxZ, maxZ + dz)
    val firstX = Mth.floor(cMinX - EPSILON)
    val firstY = Mth.floor(cMinY - EPSILON)
    val firstZ = Mth.floor(cMinZ - EPSILON)
    val alongX = Mth.floor(cMaxX + EPSILON) - firstX
    val alongY = Mth.floor(cMaxY + EPSILON) - firstY
    val alongZ = Mth.floor(cMaxZ + EPSILON) - firstZ
    if (alongX < Surroundings.WIDTH && alongY < Surroundings.HEIGHT && alongZ < Surroundings.WIDTH) {
        val pack = alongX or (alongY shl 4) or (alongZ shl 8)
        collideInAround(
            dx = dx, dy = dy, dz = dz, firstX = firstX, firstY = firstY, firstZ = firstZ, alongPack = pack,
        )
        return
    }
    colliders.collect(minX = cMinX, minY = cMinY, minZ = cMinZ, maxX = cMaxX, maxY = cMaxY, maxZ = cMaxZ)
    colliders.collide(
        dx = dx, dy = dy, dz = dz, minX = minX, minY = minY, minZ = minZ, maxX = maxX, maxY = maxY, maxZ = maxZ,
    )
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.collideInAround(
    dx: Double,
    dy: Double,
    dz: Double,
    firstX: Int,
    firstY: Int,
    firstZ: Int,
    alongPack: Int,
) {
    val around = colliders.around(firstX, firstY, firstZ)
    val mask = around.subMask(alongPack and 15, (alongPack ushr 4) and 15, (alongPack ushr 8) and 15)
    val active = around.solid and mask
    if (active == 0L) {
        colliders.movedX = dx
        colliders.movedY = dy
        colliders.movedZ = dz
        return
    }
    val minX = x - HALF_WIDTH
    val minZ = z - HALF_WIDTH
    val maxX = x + HALF_WIDTH
    val maxY = y + bbHeight
    val maxZ = z + HALF_WIDTH
    if ((around.nonCube and mask) == 0L) {
        colliders.setProbe(minX = minX, minY = y, minZ = minZ, maxX = maxX, maxY = maxY, maxZ = maxZ)
        colliders.movedX = dx
        colliders.movedY = dy
        colliders.movedZ = dz
        around.collideCubes(
            out = colliders, active = active,
            firstX = firstX, firstY = firstY, firstZ = firstZ, alongPack = alongPack,
        )
        return
    }
    colliders.collectBits(around = around, active = active, firstX = firstX, firstY = firstY, firstZ = firstZ)
    colliders.collide(
        dx = dx, dy = dy, dz = dz, minX = minX, minY = y, minZ = minZ, maxX = maxX, maxY = maxY, maxZ = maxZ,
    )
}

/**
 * @agent gemini-4-neon
 */
@Suppress("LongParameterList")
private fun PlayerMotion.stepUp(
    dx: Double,
    dz: Double,
    box: AABB,
    directX: Double,
    directY: Double,
    directZ: Double,
    lands: Boolean,
) {
    val grounded = if (lands) box.move(0.0, directY, 0.0) else box
    var region = grounded.expandTowards(dx, STEP_HEIGHT.toDouble(), dz)
    if (!lands) {
        region = region.expandTowards(0.0, -STEP_PROBE, 0.0)
    }
    colliders.collect(region.minX, region.minY, region.minZ, region.maxX, region.maxY, region.maxZ)
    for (height in colliders.stepHeights(grounded, STEP_HEIGHT, skip = directY.toFloat())) {
        colliders.collide(
            dx, height.toDouble(), dz, grounded.minX, grounded.minY, grounded.minZ,
            grounded.maxX, grounded.maxY, grounded.maxZ,
        )
        val steppedX = colliders.movedX
        val steppedZ = colliders.movedZ
        if (steppedX * steppedX + steppedZ * steppedZ > directX * directX + directZ * directZ) {
            colliders.movedX = steppedX
            colliders.movedY = colliders.movedY - (box.minY - grounded.minY)
            colliders.movedZ = steppedZ
            return
        }
    }
    colliders.movedX = directX
    colliders.movedY = directY
    colliders.movedZ = directZ
}

/**
 * Whether nothing is within [depth] below the player moved by [dx] and [dz].
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L336-L351)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 */
internal fun PlayerMotion.canFall(dx: Double, dz: Double, depth: Double): Boolean {
    val minX = x - HALF_WIDTH + EDGE_INSET + dx
    val minZ = z - HALF_WIDTH + EDGE_INSET + dz
    val width = 2 * (HALF_WIDTH - EDGE_INSET)
    val probe = AABB(minX, y - depth - EDGE_INSET, minZ, minX + width, y, minZ + width)
    for (bx in Mth.floor(probe.minX)..Mth.floor(probe.maxX)) {
        for (bz in Mth.floor(probe.minZ)..Mth.floor(probe.maxZ)) {
            for (by in Mth.floor(probe.minY) - 1..Mth.floor(probe.maxY)) {
                if (colliders.intersects(bx, by, bz, probe)) {
                    return false
                }
            }
        }
    }
    return true
}

/**
 * Whether no block collides with [box]: World.getCubes(...).isEmpty() of 1.8, CollisionGetter.noBlockCollision now.
 *
 * @agent claude-sonnet-5-5
 */
internal fun PlayerMotion.isFree(box: AABB): Boolean {
    for (bx in Mth.floor(box.minX) until Mth.floor(box.maxX + 1.0)) {
        for (bz in Mth.floor(box.minZ) until Mth.floor(box.maxZ + 1.0)) {
            for (by in Mth.floor(box.minY) - 1 until Mth.floor(box.maxY + 1.0)) {
                if (colliders.intersects(bx, by, bz, box)) return false
            }
        }
    }
    return true
}
