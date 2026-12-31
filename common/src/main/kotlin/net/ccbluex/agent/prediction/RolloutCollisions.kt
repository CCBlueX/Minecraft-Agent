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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private val DEAD_END_TURNS = doubleArrayOf(-30.0, 30.0, -55.0, 55.0, -85.0, 85.0)
private val EDGE_TURNS = doubleArrayOf(-25.0, 25.0, -50.0, 50.0, -85.0, 85.0)

/**
 * Turns a little aside when the way ahead ends at a wall or a drop, as a player does who sees it coming.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L32-L77)
 */
internal fun Rollout.avoidDeadEnd() {
    val speed = speed
    if (!onGround || scene.gait.isBridging || speed <= 0.10 || scene.gait.alignment <= 0.35) {
        return
    }
    val headingX = vx / speed
    val headingZ = vz / speed
    if (isOpen(x + headingX * 1.6, z + headingZ * 1.6, maxDrop = 2.5, maxRise = 1.15)) {
        return
    }
    val way = bestWay(DEAD_END_TURNS, lookWeight = 0.65, headingWeight = 0.45) { dx, dz ->
        isOpen(x + dx * 1.6, z + dz * 1.6, maxDrop = 2.0, maxRise = 1.0)
    }
    if (way != null) {
        vx = (0.74 * headingX + 0.26 * way.x) * speed
        vz = (0.74 * headingZ + 0.26 * way.z) * speed
    } else {
        vx *= 0.72
        vz *= 0.72
        splitVelocity()
    }
}

/**
 * One tick over the ground, along walls, up steps and over edges.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L79-L116)
 */
internal fun Rollout.moveAcross(tick: Int) {
    val speed = speed
    val isWalking = onGround && !scene.gait.isBridging
    val drift = if (isWalking && speed > 0.08) driftToMiddle(speed, tick) else Vec3.ZERO
    val nextX = x + vx + drift.x
    val nextZ = z + vz + drift.z
    if (isWalking && speed > 0.14 && scene.gait.alignment > 0.45) {
        jumpUpAhead(speed)
    }
    when {
        ground.collides(nextX, y, nextZ) -> climbOrSlide(nextX, nextZ)
        isWalking && onGround && speed > 0.04 -> walk(nextX, nextZ)
        else -> {
            x = nextX
            z = nextZ
            if (scene.gait.isBridging) {
                onGround = true
                vy = 0.0
                y += scene.climbRate * 0.93.pow(tick)
            }
        }
    }
}

/**
 * One tick through the air, back to the ground it came from when it would fall next to it.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L118-L176)
 */
internal fun Rollout.moveInAir() {
    val nextY = y + vy
    if (vy > 0.0 && ground.collides(x, nextY, z)) {
        vy = 0.0
        return
    }
    if (vy <= 0.0 && (tryLand(nextY) || tryStayOnGround(nextY))) {
        return
    }
    y = nextY
    vy = Velocity.fall(vy)
}

private fun Rollout.tryLand(nextY: Double): Boolean {
    val floor = ground.floorBelow(x = x, y = y, z = z, maxDrop = maxOf(0.4, -vy + 0.15), maxRise = 0.1)
    if (floor == null || nextY > floor + 0.02) {
        return false
    }
    land(floor)
    return true
}

/**
 * Players rarely run off into the void, so a fall into it ends on the closest ground.
 */
private fun Rollout.tryStayOnGround(nextY: Double): Boolean {
    val height = kinematics.pos.y
    val isOverVoid = !scene.isFallingDeep && nextY <= height + 0.05 &&
        ground.floorBelow(x = x, y = y, z = z, maxDrop = 4.5, maxRise = 0.1) == null
    if (!isOverVoid) {
        return false
    }
    val floor = ground.floorAround(x = x, y = height + 0.3, z = z, maxDrop = 0.9, maxRise = 0.25) ?: return false
    x = floor.x
    z = floor.z
    land(floor.y)
    return true
}

/**
 * How far it moves to the middle of a bridge one block wide. Also notes once such a bridge has widened again.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L178-L223)
 */
private fun Rollout.driftToMiddle(speed: Double, tick: Int): Vec3 {
    val nextX = x + vx
    val nextZ = z + vz
    val leftX = -vz / speed
    val leftZ = vx / speed
    fun hasFloorAside(blocks: Double) =
        hasFloor(nextX + leftX * blocks, nextZ + leftZ * blocks, maxDrop = 2.0, maxRise = 0.6)

    val hasLeft = hasFloorAside(1.0)
    val hasRight = hasFloorAside(-1.0)
    if (!hasLeft && !hasRight && hasFloor(nextX, nextZ, maxDrop = 1.5, maxRise = 0.6)) {
        val offset = (Mth.floor(nextX) + 0.5 - nextX) * leftX + (Mth.floor(nextZ) + 0.5 - nextZ) * leftZ
        return Vec3(leftX * offset * 0.35, 0.0, leftZ * offset * 0.35)
    }
    if (scene.isOnBridge && !hasReachedIsland && hasLeft && hasRight && tick >= 4) {
        hasReachedIsland = hasFloorAside(2.0) && hasFloorAside(-2.0)
    }
    return Vec3.ZERO
}

/**
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L225-L236)
 */
private fun Rollout.jumpUpAhead(speed: Double) {
    val aheadX = x + (vx / speed) * 0.75
    val aheadZ = z + (vz / speed) * 0.75
    if (!ground.collides(aheadX, y, aheadZ)) {
        return
    }
    val top = ground.floorBelow(x = aheadX, y = y + 0.55, z = aheadZ, maxDrop = 0.6, maxRise = 0.75)
    if (top != null && top - y in 0.62..1.25 && !ground.collides(aheadX, top, aheadZ)) {
        jump()
    }
}

/**
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L238-L259)
 */
private fun Rollout.walk(nextX: Double, nextZ: Double) {
    val floor = ground.floorBelow(x = nextX, y = y, z = nextZ, maxDrop = 2.5, maxRise = 0.65)
    if (floor == null) {
        leapOrTurn(nextX, nextZ)
        return
    }
    x = nextX
    z = nextZ
    if (floor < y - 0.62) {
        onGround = false
    } else if (floor <= y + 0.62) {
        y = floor
        vy = 0.0
    }
}

/**
 * Up what is no higher than a jump, else along the wall.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L261-L306)
 */
private fun Rollout.climbOrSlide(nextX: Double, nextZ: Double) {
    val top = ground.floorBelow(x = nextX, y = y + 0.55, z = nextZ, maxDrop = 0.6, maxRise = 0.65)
        ?.takeIf { !ground.collides(nextX, it, nextZ) }
    if (top != null && top - y <= 0.62) {
        x = nextX
        y = top
        z = nextZ
        vy = 0.0
        onGround = true
    } else if (top != null && top - y <= 1.25 && scene.gait.alignment > 0.25) {
        x = nextX
        z = nextZ
        if (onGround) {
            jump()
        }
        y = minOf(top, y + maxOf(0.30, vy))
    } else {
        slide(nextX, nextZ)
    }
}

private fun Rollout.slide(nextX: Double, nextZ: Double) {
    val isFreeAlongX = !ground.collides(nextX, y, z)
    val isFreeAlongZ = !ground.collides(x, y, nextZ)
    if (isFreeAlongX == isFreeAlongZ) {
        vx *= 0.2
        vz *= 0.2
    } else if (isFreeAlongX) {
        x = nextX
        vx *= 0.75
        vz = 0.0
    } else {
        z = nextZ
        vx = 0.0
        vz *= 0.75
    }
    splitVelocity()
}

/**
 * Over a gap it can jump, else along the edge.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L308-L345)
 */
private fun Rollout.leapOrTurn(nextX: Double, nextZ: Double) {
    val speed = speed
    if (speed > 0.16 && scene.gait.alignment > 0.4 && hasLandingAhead(speed)) {
        x = nextX
        z = nextZ
        jump()
        return
    }
    val step = maxOf(speed, 0.35)
    val way = bestWay(EDGE_TURNS, lookWeight = 0.7, headingWeight = 0.5) { dx, dz ->
        isOpen(x + dx * step, z + dz * step, maxDrop = 1.5, maxRise = 0.6) &&
            hasFloor(x + dx * 0.9, z + dz * 0.9, maxDrop = 1.5, maxRise = 0.6)
    }
    if (way != null) {
        vx = way.x * speed * 0.85
        vz = way.z * speed * 0.85
        x += vx
        z += vz
    } else {
        vx *= 0.15
        vz *= 0.15
    }
    splitVelocity()
}

private fun Rollout.hasLandingAhead(speed: Double): Boolean = (2..4).any { blocks ->
    ground.floorBelow(
        x = x + vx / speed * blocks,
        y = y + 0.5,
        z = z + vz / speed * blocks,
        maxDrop = 2.5,
        maxRise = 0.6,
    ) != null
}

private fun Rollout.isOpen(x: Double, z: Double, maxDrop: Double, maxRise: Double): Boolean =
    !ground.collides(x, y, z) && hasFloor(x, z, maxDrop, maxRise)

private fun Rollout.hasFloor(x: Double, z: Double, maxDrop: Double, maxRise: Double): Boolean =
    ground.floorBelow(x = x, y = y, z = z, maxDrop = maxDrop, maxRise = maxRise) != null

/**
 * The way of those [turns] degrees off the present one that [isOpen] and that is closest to where the player looks and
 * goes, null when none is open.
 *
 * From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L347-L379)
 */
private inline fun Rollout.bestWay(
    turns: DoubleArray,
    lookWeight: Double,
    headingWeight: Double,
    isOpen: (dx: Double, dz: Double) -> Boolean,
): Vec3? {
    val heading = atan2(-vx, vz)
    val look = Math.toRadians(yRot)
    var bestScore = Double.NEGATIVE_INFINITY
    var best: Vec3? = null
    for (turn in turns) {
        val yaw = heading + Math.toRadians(turn)
        val dx = -sin(yaw)
        val dz = cos(yaw)
        val score = cos(yaw - look) * lookWeight + cos(Math.toRadians(turn)) * headingWeight
        if (score > bestScore && isOpen(dx, dz)) {
            bestScore = score
            best = Vec3(dx, 0.0, dz)
        }
    }
    return best
}
