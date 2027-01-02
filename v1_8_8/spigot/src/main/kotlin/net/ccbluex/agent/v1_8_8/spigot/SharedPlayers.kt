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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.PlayerPose
import net.ccbluex.agent.natives.PlayerState
import net.ccbluex.agent.natives.StuckBlock
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Mechanics
import net.minecraft.server.v1_8_R3.Enchantment
import net.minecraft.server.v1_8_R3.EnchantmentManager
import net.minecraft.server.v1_8_R3.Entity
import net.minecraft.server.v1_8_R3.EntityHorse
import net.minecraft.server.v1_8_R3.EntityHuman
import net.minecraft.server.v1_8_R3.EntityLiving
import net.minecraft.server.v1_8_R3.GenericAttributes
import net.minecraft.server.v1_8_R3.Material
import net.minecraft.server.v1_8_R3.MobEffectList
import java.lang.reflect.Field

private val JUMP_DELAY: Field = EntityLiving::class.java.getDeclaredField("bn").apply { isAccessible = true }
private val IN_WEB: Field = Entity::class.java.getDeclaredField("H").apply { isAccessible = true }
private const val SPRINT = 1.0 + 0.3f
private const val MAX_DEPTH_STRIDER = 3

/**
 * Writes where this player is and how it moves to [player]. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
internal fun EntityHuman.copyTo(player: PlayerState) {
    val source = this
    player.apply {
        pos = Vec3(source.locX, source.locY, source.locZ)
        deltaMovement = Vec3(source.motX, source.motY, source.motZ)
        fallDistance = source.fallDistance.toDouble()
        support = null
        jumpDelay = JUMP_DELAY.getInt(source)
        pose = if (source.isSneaking) PlayerPose.CROUCHING else PlayerPose.STANDING
        stuck = if (IN_WEB.getBoolean(source)) StuckBlock.COBWEB else StuckBlock.FREE
        onGround = source.onGround
        horizontalCollision = source.positionChanged
        isSprinting = source.isSprinting
        wasSneaking = source.isSneaking
        isEyeInWater = source.a(Material.WATER)
    }
}

/**
 * What moves this entity now: its speed, effects, boots and the item in use. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
internal fun EntityLiving.motionTraits(): MotionTraits {
    val speed = getAttributeInstance(GenericAttributes.MOVEMENT_SPEED)
    val walkingSpeed = if (isSprinting) speed.value / SPRINT else speed.value
    val depthStrider = EnchantmentManager.getEnchantmentLevel(Enchantment.DEPTH_STRIDER.id, getEquipment(1))
    val jumpBoost = getEffect(MobEffectList.JUMP)?.let { it.amplifier + 1 } ?: 0
    val player = this as? EntityHuman
    return MotionTraits(
        walkingSpeed = walkingSpeed.toFloat(),
        sprintingSpeed = (walkingSpeed * SPRINT).toFloat(),
        jumpStrength = (this as? EntityHorse)?.jumpStrength?.toFloat() ?: 0.42f,
        jumpBoost = jumpBoost * 0.1f,
        stepHeight = if (player != null) MotionTraits.DEFAULT.stepHeight else S,
        safeFallDistance = 3.0 + jumpBoost,
        submergedMiningSpeed = if (EnchantmentManager.j(this)) 1f else MotionTraits.DEFAULT.submergedMiningSpeed,
        airPerTick = if (hasEffect(MobEffectList.WATER_BREATHING) || player?.abilities?.isInvulnerable == true) {
            0f
        } else {
            1f / (EnchantmentManager.getOxygenEnchantmentLevel(this) + 1)
        },
        waterEfficiency = depthStrider.coerceAtMost(MAX_DEPTH_STRIDER) / MAX_DEPTH_STRIDER.toFloat(),
        canSprint = player == null ||
            (player.foodData.foodLevel > 6 || player.abilities.canFly) && !hasEffect(MobEffectList.BLINDNESS),
        itemUse = if (player?.bS() == true) MotionTraits.ItemUse() else null,
        mechanics = Mechanics.V1_8,
    )
}
