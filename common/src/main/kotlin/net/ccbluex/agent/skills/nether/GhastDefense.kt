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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LargeFireball
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import kotlin.math.hypot

private const val FIREBALL_DANGER_RADIUS = 3.5
private const val FIREBALL_DEFLECT_MARGIN = 1.4
private const val POTION_DRINK_TICKS = 40

/**
 * Threat geometry for ghast fireballs and Nether fire hazards.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object GhastDefense {

    /**
     * Nearest alive [LargeFireball] within [maxDistance] whose trajectory heads toward [player] within danger radius;
     * null when none threatens the player.
     */
    @JvmStatic
    @JvmOverloads
    public fun incomingFireball(
        level: Level,
        player: Player,
        maxDistance: Double = 28.0,
    ): LargeFireball? {
        val eye = player.eyePosition
        val box = player.boundingBox.inflate(maxDistance)
        return level.getEntitiesOfClass(LargeFireball::class.java, box) { fireball ->
            fireball.isAlive && !fireball.isRemoved && isApproaching(fireball, eye)
        }.minByOrNull { it.distanceToSqr(player) }
    }

    /**
     * Computes a perpendicular horizontal sidestep target [distance] blocks away from an approaching fireball's path.
     */
    @JvmStatic
    @JvmOverloads
    public fun sidestepTarget(
        playerPos: Vec3,
        fireballPos: Vec3,
        fireballVel: Vec3,
        distance: Double = 4.0,
    ): Vec3 {
        val speed = hypot(fireballVel.x, fireballVel.z)
        val (dirX, dirZ) = if (speed > 1.0E-4) {
            fireballVel.x / speed to fireballVel.z / speed
        } else {
            val dx = playerPos.x - fireballPos.x
            val dz = playerPos.z - fireballPos.z
            val len = hypot(dx, dz).coerceAtLeast(1.0E-4)
            dx / len to dz / len
        }
        val perpX = -dirZ
        val perpZ = dirX
        val cross = (playerPos.x - fireballPos.x) * perpX + (playerPos.z - fireballPos.z) * perpZ
        val sign = if (cross >= 0.0) 1.0 else -1.0
        return Vec3(playerPos.x + perpX * sign * distance, playerPos.y, playerPos.z + perpZ * sign * distance)
    }

    /**
     * Whether [fireball] is moving toward [target] with closest horizontal/3D approach inside [FIREBALL_DANGER_RADIUS].
     */
    @JvmStatic
    public fun isApproaching(fireball: LargeFireball, target: Vec3): Boolean {
        val vel = fireball.deltaMovement
        val speedSqr = vel.lengthSqr()
        if (speedSqr < 1.0E-6) return fireball.position().distanceTo(target) <= FIREBALL_DANGER_RADIUS
        val rel = target.subtract(fireball.position())
        val dot = rel.dot(vel)
        if (dot <= 0.0) return false
        val t = dot / speedSqr
        val closest = fireball.position().add(vel.scale(t))
        return closest.distanceTo(target) <= FIREBALL_DANGER_RADIUS
    }
}

/**
 * Drinks a carried Fire Resistance potion if the player does not already have [MobEffects.FIRE_RESISTANCE]; true when
 * protected now.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.drinkFireResistance(timeoutTicks: Int = POTION_DRINK_TICKS): Boolean {
    if (body.player.hasEffect(MobEffects.FIRE_RESISTANCE)) return true
    val slot = fireResistancePotionSlot() ?: return false
    val beforeCount = body.player.inventory.getItem(slot).count
    try {
        val hotbar = hold(slot)
        body.selectHotbarSlot(hotbar)
        body.startUsingItem(InteractionHand.MAIN_HAND)
        tickConditional(timeoutTicks) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            !body.player.isAlive ||
                body.player.hasEffect(MobEffects.FIRE_RESISTANCE) ||
                body.player.inventory.getItem(hotbar).count < beforeCount ||
                !body.player.inventory.getItem(hotbar).`is`(Items.POTION)
        }
    } finally {
        if (body.isUsingItem) body.releaseUsingItem()
        body.releaseHotbarSlot()
    }
    return body.player.hasEffect(MobEffects.FIRE_RESISTANCE)
}

/**
 * Deflects an approaching ghast [fireball] by punching it back when within attack reach, or sidesteps perpendicular to
 * its path otherwise; true when a defensive action was taken.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.defendAgainstFireball(fireball: LargeFireball): Boolean {
    if (!fireball.isAlive || fireball.isRemoved) return false
    val player = body.player
    val dist = player.distanceTo(fireball).toDouble()
    val aim = ViewRotation.fromVector(fireball.boundingBox.center.subtract(player.eyePosition))
    if (dist <= body.maxAttackReach + FIREBALL_DEFLECT_MARGIN) {
        takeMovement()
        body.look(aim, LookPurpose.STEER)
        body.attack(fireball)
        body.swing(InteractionHand.MAIN_HAND)
        return true
    }
    val dodge = GhastDefense.sidestepTarget(player.position(), fireball.position(), fireball.deltaMovement)
    walkTo(dodge, 0.5)
    body.look(aim, LookPurpose.AIM)
    return true
}

/**
 * One-tick Nether defense reflex: deflects or sidesteps any incoming ghast fireball; true when actively defending this
 * tick.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.tickNetherDefense(): Boolean {
    val fireball = GhastDefense.incomingFireball(body.level, body.player) ?: return false
    return defendAgainstFireball(fireball)
}

/**
 * Whether any lava, fire, or magma block lies within [radius] blocks of the player.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.isNearFireHazard(radius: Int = 3): Boolean {
    val level = body.level
    val feet = body.player.blockPosition()
    return BlockPos.betweenClosed(feet.offset(-radius, -1, -radius), feet.offset(radius, 1, radius)).any { pos ->
        val state = level.getBlockState(pos)
        state.`is`(Blocks.LAVA) || state.`is`(Blocks.FIRE) || state.`is`(Blocks.MAGMA_BLOCK)
    }
}

/**
 * Inventory slot holding a Fire Resistance potion, or null when absent.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.fireResistancePotionSlot(): Int? {
    val inventory = body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
        val stack = inventory.getItem(slot)
        stack.`is`(Items.POTION) && stack.potionEffects?.any { it.effect == MobEffects.FIRE_RESISTANCE } == true
    }
}
