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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.isHolding
import net.ccbluex.agent.world.entity.launchMovement
import net.ccbluex.agent.world.item.Items
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Aiming checks, thrown prediction and reach measurements for a [BuiltInFight], including client view-lag when an
 * opponent's network latency is reported.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BuiltInFight.aimed(rotation: ViewRotation, tolerance: Double): Boolean =
    Aiming.aimed(body.sentRotation, rotation, tolerance)

internal fun BuiltInFight.aimedXRot(xRot: Float, tolerance: Double): Boolean =
    aimed(ViewRotation(yRot, xRot), tolerance)

internal fun BuiltInFight.aimedAt(entity: Entity): Boolean {
    val eye = player.eyePosition
    val point = Aiming.nearestPoint(entity, eye)
    return aimed(Aiming.rotation(eye, point), Aiming.hitTolerance(point.distanceTo(eye)))
}

internal fun BuiltInFight.aimedAtPoint(point: Vec3): Boolean {
    val eye = player.eyePosition
    val tolerance = atan2(0.3, max(0.5, eye.distanceTo(point))) * (180.0 / PI)
    return aimed(Aiming.rotation(eye, point), tolerance)
}

/**
 * Where to look so that [shot] meets what is at [point] and moves on with the target. Where that gets out of reach it
 * leads by as much as it can, and looks straight at [point] when that is too far already. The server adds [movement].
 *
 * @agent claude-opus-5-6
 */
internal fun BuiltInFight.throwAt(
    point: Vec3,
    shot: Shot,
    movement: Vec3 = player.launchMovement(mechanics),
): ViewRotation {
    val eye = player.eyePosition
    val source = Launch.sourceOf(eye, point.subtract(eye), mechanics)
    val launch = Launch(body.level, player, eye, source, shot, mechanics, movement)
    val motion = targetMotion().multiply(1.0, 0.5, 1.0)
    val flight = listOf(1.0, 0.75, 0.5, 0.25, 0.0).firstNotNullOfOrNull { launch.flightTo(point, motion.scale(it)) }
    return flight?.rotation ?: Aiming.rotation(eye, point)
}

internal fun BuiltInFight.maxReach(): Double = if (rules.reach > 0) rules.reach else body.maxAttackReach

internal fun BuiltInFight.minReach(): Double = if (rules.reach > 0) 0.0 else body.minAttackReach

internal fun BuiltInFight.swingReach(): Double = maxReach() * skillLevel.reach - striking.reachSlack

internal fun BuiltInFight.reachDistance(entity: Entity): Double =
    player.eyePosition.distanceTo(Aiming.nearestPoint(entity, player.eyePosition))

internal fun BuiltInFight.inReach(entity: Entity): Boolean {
    val distance = reachDistance(entity)
    if (distance < minReach()) return false
    return if (entity is LivingEntity) seenDistance(entity, distance) <= swingReach() else distance <= maxReach()
}

/**
 * Whether [point] is within the reach for blocks, or up to [slack] past it.
 *
 * @agent claude-opus-5-6
 */
internal fun BuiltInFight.canReach(point: Vec3, slack: Double = 0.0): Boolean =
    point.distanceTo(player.eyePosition) <= player.blockInteractionRange() + slack

internal fun BuiltInFight.seenDistance(entity: LivingEntity, distance: Double): Double {
    val lag = viewLag(entity)
    if (lag == 0L) return distance
    val old = eyes.at(clock(), lag) ?: return distance
    val eye = Vec3(old.x, player.eyeY, old.z)
    return max(distance, Aiming.nearestPoint(entity, eye).distanceTo(eye))
}

internal fun BuiltInFight.viewLag(entity: Entity): Long =
    (entity as? Player)?.latency?.takeIf { it > 0 }?.let(EyeTrail::viewLag) ?: 0L

internal fun BuiltInFight.distance(): Double = target?.let(::reachDistance) ?: Double.MAX_VALUE

internal fun BuiltInFight.horizontalDistance(): Double =
    target?.let { Aiming.horizontal(player.position(), it.position()) } ?: Double.MAX_VALUE

internal fun BuiltInFight.hasLineOfSight(entity: Entity): Boolean = player.hasLineOfSight(entity)

internal fun BuiltInFight.aimPoint(target: LivingEntity): Vec3 {
    val seenAt = target.position()
    val y = max(seenAt.y + 0.5, min(seenAt.y + target.bbHeight - 0.2, player.eyeY))
    return Vec3(seenAt.x, y, seenAt.z)
}

internal fun BuiltInFight.health(): Double =
    (player.health + player.absorptionAmount).toDouble() / player.maxHealth

internal fun BuiltInFight.low(share: Double): Boolean = health() < share * style.heal

internal fun BuiltInFight.backOff() {
    forward = if (style.retreats) -1f else 0f
}

internal fun BuiltInFight.slow(hard: Int, slowest: Int): Int =
    hard + ((slowest - hard) * use.slowness).roundToInt()

internal fun BuiltInFight.clickLands(): Boolean = random.nextDouble() < 0.5 + 0.5 * use.placement

internal fun BuiltInFight.placementNoise(): Double = random.nextGaussian() * (1 - use.placement) * 2.5

internal fun BuiltInFight.carriesTotems(): Boolean =
    hands.offHand.isOf(Items.TOTEM_OF_UNDYING) || hands.has { it.isOf(Items.TOTEM_OF_UNDYING) }

/**
 * Whether a few hits with a blade end [target], so nothing slower is worth starting. One that holds a totem counts
 * from [totemLife] down.
 *
 * @agent claude-opus-5-6
 */
internal fun BuiltInFight.canFinish(target: LivingEntity, totemLife: Double = 0.0): Boolean =
    Striking.life(target) <= (if (target.isHolding(Items.TOTEM_OF_UNDYING)) totemLife else 8.0) &&
        hands.has { it.isBlade }
