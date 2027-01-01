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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.natives.NativePlayer
import net.ccbluex.agent.natives.NativePose
import net.ccbluex.agent.natives.NativeStuck
import net.ccbluex.agent.natives.NativeTraits
import net.ccbluex.agent.simulation.EntityFields
import net.minecraft.core.Holder
import net.minecraft.resources.Identifier
import net.minecraft.tags.FluidTags
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeInstance
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.PowderSnowBlock

private val SPRINTING = AttributeModifier(
    Identifier.withDefaultNamespace("sprinting"), 0.3f.toDouble(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
)

/**
 * What moves this player now: attributes, effects and boots. Call on the game thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LivingEntity.nativeTraits(): NativeTraits {
    fun value(attribute: Holder<Attribute>) = getAttributeValue(attribute).toFloat()
    val speed = AttributeInstance(Attributes.MOVEMENT_SPEED) {}
    getAttribute(Attributes.MOVEMENT_SPEED)?.let(speed::replaceFrom)
    speed.removeModifier(SPRINTING.id())
    val walkingSpeed = speed.value.toFloat()
    speed.addTransientModifier(SPRINTING)
    return NativeTraits(
        walkingSpeed = walkingSpeed,
        sprintingSpeed = speed.value.toFloat(),
        sneakingSpeed = value(Attributes.SNEAKING_SPEED),
        jumpStrength = value(Attributes.JUMP_STRENGTH),
        jumpBoost = jumpBoostPower,
        stepHeight = maxUpStep(),
        gravity = gravity,
        frictionModifier = value(Attributes.FRICTION_MODIFIER),
        airDragModifier = value(Attributes.AIR_DRAG_MODIFIER),
        waterEfficiency = value(Attributes.WATER_MOVEMENT_EFFICIENCY),
        movementEfficiency = value(Attributes.MOVEMENT_EFFICIENCY),
        bounciness = getAttributeValue(Attributes.BOUNCINESS),
        scale = scale,
        levitation = amplifier(MobEffects.LEVITATION),
        hasSlowFalling = hasEffect(MobEffects.SLOW_FALLING),
        hasDolphinsGrace = hasEffect(MobEffects.DOLPHINS_GRACE),
        hasWeaving = hasEffect(MobEffects.WEAVING),
        walksOnPowderSnow = PowderSnowBlock.canEntityWalkOnPowderSnow(this),
        canSprint = this !is Player || foodData.hasEnoughFood() || abilities.mayfly,
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun LivingEntity.amplifier(effect: Holder<MobEffect>): Int? = getEffect(effect)?.amplifier

/**
 * Where this player is and how it moves, for the native library to go on from. Call on the game thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun Player.toNative(): NativePlayer = NativePlayer().also(::copyTo)

/**
 * @agent claude-opus-5-6
 */
internal fun Player.copyTo(player: NativePlayer) {
    val source = this
    player.apply {
        pos = source.position().toAgent()
        deltaMovement = source.deltaMovement.toAgent()
        fallDistance = source.fallDistance
        support = source.mainSupportingBlockPos.orElse(null)?.toAgent()
        jumpDelay = EntityFields.noJumpDelay(source)
        pose = when (source.pose) {
            Pose.CROUCHING -> NativePose.CROUCHING
            Pose.SWIMMING -> NativePose.SWIMMING
            else -> NativePose.STANDING
        }
        stuck = stuckIn(EntityFields.stuckSpeedMultiplier(source).x)
        onGround = source.onGround()
        horizontalCollision = source.horizontalCollision
        minorHorizontalCollision = source.minorHorizontalCollision
        isSprinting = source.isSprinting
        isSwimming = source.isSwimming
        wasSneaking = source.isShiftKeyDown
        isEyeInWater = source.isEyeInFluid(FluidTags.WATER)
        isInPowderSnow = source.isInPowderSnow
    }
}

/**
 * The block that slows a player down to [multiplier] of its sideways motion.
 *
 * @agent claude-opus-5-6
 */
private fun stuckIn(multiplier: Double): NativeStuck = when (multiplier) {
    0.0 -> NativeStuck.FREE
    0.25 -> NativeStuck.COBWEB
    0.5 -> NativeStuck.COBWEB_WEAVING
    0.8f.toDouble() -> NativeStuck.SWEET_BERRY_BUSH
    else -> NativeStuck.POWDER_SNOW
}
