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
import net.ccbluex.agent.natives.PlayerPose
import net.ccbluex.agent.natives.PlayerState
import net.ccbluex.agent.natives.StuckBlock
import net.ccbluex.agent.simulation.EntityFields
import net.ccbluex.agent.simulation.MotionTraits
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.FluidTags
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeInstance
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.UseEffects
import net.minecraft.world.level.block.PowderSnowBlock
import net.minecraft.world.level.gamerules.GameRules

private val SPRINTING = AttributeModifier(
    Identifier.withDefaultNamespace("sprinting"), 0.3f.toDouble(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
)

/**
 * What moves this entity now: attributes, effects, what it wears and uses. Call on the game thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LivingEntity.motionTraits(): MotionTraits {
    fun value(attribute: Holder<Attribute>) = getAttributeValue(attribute).toFloat()
    val speed = value(Attributes.MOVEMENT_SPEED)
    val speeds = if (this is Player) getAttribute(Attributes.MOVEMENT_SPEED)?.speeds() else null
    return MotionTraits(
        walkingSpeed = speeds?.first ?: speed,
        sprintingSpeed = speeds?.second ?: speed,
        sneakingSpeed = if (this is Player) value(Attributes.SNEAKING_SPEED) else 1f,
        jumpStrength = value(Attributes.JUMP_STRENGTH),
        jumpBoost = jumpBoostPower,
        stepHeight = maxUpStep(),
        gravity = gravity,
        safeFallDistance = getAttributeValue(Attributes.SAFE_FALL_DISTANCE),
        fallDamageMultiplier = if (fallsUnhurt()) 0.0 else getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER),
        frictionModifier = value(Attributes.FRICTION_MODIFIER),
        airDragModifier = value(Attributes.AIR_DRAG_MODIFIER),
        waterEfficiency = value(Attributes.WATER_MOVEMENT_EFFICIENCY),
        movementEfficiency = value(Attributes.MOVEMENT_EFFICIENCY),
        bounciness = getAttributeValue(Attributes.BOUNCINESS),
        scale = scale,
        submergedMiningSpeed = if (this is Player) value(Attributes.SUBMERGED_MINING_SPEED) else 1f,
        airPerTick = if (needsNoAir()) 0f else 1 / (value(Attributes.OXYGEN_BONUS) + 1),
        levitation = amplifier(MobEffects.LEVITATION),
        hasSlowFalling = hasEffect(MobEffects.SLOW_FALLING),
        hasDolphinsGrace = hasEffect(MobEffects.DOLPHINS_GRACE),
        hasWeaving = hasEffect(MobEffects.WEAVING),
        walksOnPowderSnow = PowderSnowBlock.canEntityWalkOnPowderSnow(this),
        canSprint = this !is Player || !isMobilityRestricted && (foodData.hasEnoughFood() || abilities.mayfly),
        itemUse = if (isUsingItem && !isPassenger) useItem.motionWhileUsed() else null,
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun LivingEntity.needsNoAir() =
    canBreatheUnderwater() || MobEffectUtil.hasWaterBreathing(this) || this is Player && abilities.invulnerable

/**
 * Whether the server spares players what a fall does; a client is not told.
 *
 * @agent claude-opus-5-6
 */
private fun LivingEntity.fallsUnhurt(): Boolean =
    this is Player && (level() as? ServerLevel)?.gameRules?.get(GameRules.FALL_DAMAGE) == false

/**
 * The walking and the sprinting speed.
 *
 * @agent claude-opus-5-6
 */
private fun AttributeInstance.speeds(): Pair<Float, Float> {
    if (modifiers.all { it.`is`(SPRINTING.id()) }) {
        val (walking, sprinting) = listOf(baseValue, baseValue * (1 + SPRINTING.amount()))
        return attribute.value().run { sanitizeValue(walking).toFloat() to sanitizeValue(sprinting).toFloat() }
    }
    val speed = AttributeInstance(attribute) {}
    speed.replaceFrom(this)
    speed.removeModifier(SPRINTING.id())
    val walkingSpeed = speed.value.toFloat()
    speed.addTransientModifier(SPRINTING)
    return walkingSpeed to speed.value.toFloat()
}

/**
 * The mining efficiency without what the tool in the main hand gives, now or until the last switch: a server tells a
 * client of a switch later than the client knows of it.
 *
 * @agent claude-opus-5-6
 */
internal fun Player.ownMiningEfficiency(): Double {
    val efficiency = getAttribute(Attributes.MINING_EFFICIENCY) ?: return 0.0
    if (efficiency.modifiers.isEmpty()) return efficiency.value
    val own = AttributeInstance(efficiency.attribute) {}
    own.replaceFrom(efficiency)
    efficiency.modifiers.filter { it.id().path.endsWith("/mainhand") }.forEach { own.removeModifier(it.id()) }
    mainHandItem.forEachModifier(EquipmentSlot.MAINHAND) { attribute, modifier ->
        if (attribute == efficiency.attribute) own.removeModifier(modifier.id())
    }
    return own.value
}

/**
 * @agent claude-opus-5-6
 */
private fun ItemStack.motionWhileUsed(): MotionTraits.ItemUse {
    val effects = getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT)
    return MotionTraits.ItemUse(effects.speedMultiplier(), effects.canSprint())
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
public fun Player.toNative(): PlayerState = PlayerState().also(::copyTo)

/**
 * @agent claude-opus-5-6
 */
internal fun Player.copyTo(player: PlayerState) {
    val source = this
    player.apply {
        pos = source.position().toAgent()
        deltaMovement = source.deltaMovement.toAgent()
        fallDistance = source.fallDistance
        support = source.mainSupportingBlockPos.orElse(null)?.toAgent()
        jumpDelay = EntityFields.noJumpDelay(source)
        pose = when (source.pose) {
            Pose.CROUCHING -> PlayerPose.CROUCHING
            Pose.SWIMMING -> PlayerPose.SWIMMING
            else -> PlayerPose.STANDING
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
private fun stuckIn(multiplier: Double): StuckBlock = when (multiplier) {
    0.0 -> StuckBlock.FREE
    0.25 -> StuckBlock.COBWEB
    0.5 -> StuckBlock.COBWEB_WEAVING
    0.8f.toDouble() -> StuckBlock.SWEET_BERRY_BUSH
    else -> StuckBlock.POWDER_SNOW
}
