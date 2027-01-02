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

package net.ccbluex.agent.world.entity

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.ItemStack
import java.util.UUID

/**
 * An entity as the agents see it. The adapter wraps the game's entities; two wrappers of one entity are equal.
 *
 * @agent claude-opus-5-5
 */
public interface Entity {

    public val id: Int

    public val uuid: UUID

    public val x: Double

    public val y: Double

    public val z: Double

    public fun position(): Vec3

    /**
     * Where it was at the start of the tick.
     */
    public fun oldPosition(): Vec3

    /**
     * Where the server last sent it to; a client moves everyone else there over a few ticks. [position] elsewhere, and
     * for a passenger, which the server sends nowhere.
     */
    public val serverPosition: Vec3 get() = position()

    /**
     * Between [oldPosition] and [position], [partialTick] of the way.
     */
    public fun getPosition(partialTick: Float): Vec3

    public fun blockPosition(): BlockPos

    public val boundingBox: AABB

    public val deltaMovement: Vec3

    public val bbWidth: Float

    public val bbHeight: Float

    public val eyeHeight: Float

    public val eyePosition: Vec3

    public val eyeY: Double

    public val yRot: Float

    public val xRot: Float

    public fun getViewVector(partialTick: Float): Vec3

    public val lookAngle: Vec3

    public val tickCount: Int

    public val isAlive: Boolean

    public val isRemoved: Boolean

    public val isSpectator: Boolean

    public val isPickable: Boolean

    /**
     * How far past its box a ray still picks it.
     */
    public val pickRadius: Float

    public val isInvisible: Boolean

    public val isPassenger: Boolean

    public val isInWater: Boolean

    public val blockY: Int get() = blockPosition().y

    public val passengers: List<Entity>

    public fun onGround(): Boolean

    public fun level(): Level

    public val vehicle: Entity?

    /**
     * The vehicle it steers, when it rides one.
     */
    public val controlledVehicle: Entity?

    public val rootVehicle: Entity

    public fun getPassengerRidingPosition(passenger: Entity): Vec3

    public fun distanceTo(other: Entity): Float

    public fun distanceToSqr(other: Entity): Double

    public fun distanceToSqr(point: Vec3): Double

    public val name: String

    public val scoreboardName: String

    /**
     * The entity type's id, such as `minecraft:villager`.
     */
    public val typeId: String

    /**
     * The name a name tag or a command gave it; null without one.
     */
    public val customName: String?

    public val isCustomNameVisible: Boolean

    public companion object {
        public const val DEFAULT_BB_WIDTH: Float = 0.6f
        public const val DEFAULT_BB_HEIGHT: Float = 1.8f
        public const val SWIMMING_BB_HEIGHT: Float = 0.6f
        public const val DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2: Float = 0.2f
        public const val DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5: Double = 0.500001
        public const val TOTAL_AIR_SUPPLY: Int = 300
    }
}

/**
 * @agent claude-opus-5-5
 */
public interface LivingEntity : Entity {

    public val health: Float

    public val maxHealth: Float

    public val absorptionAmount: Float

    public val hurtTime: Int

    public val isBlocking: Boolean

    public val isUsingItem: Boolean

    public val useItem: ItemStack

    public val mainHandItem: ItemStack

    public val offhandItem: ItemStack

    /**
     * Closest distance from the eyes at which a hit with [mainHandItem] lands.
     */
    public val minAttackReach: Double

    /**
     * Farthest distance from the eyes at which a hit with [mainHandItem] lands.
     */
    public val maxAttackReach: Double

    public fun getItemInHand(hand: net.ccbluex.agent.world.InteractionHand): ItemStack

    public fun getItemBySlot(slot: EquipmentSlot): ItemStack

    public fun hasEffect(effect: MobEffect): Boolean

    public fun getEffect(effect: MobEffect): MobEffectInstance?

    public val activeEffects: Collection<MobEffectInstance>

    public fun getAttributeValue(attribute: Attribute): Double

    /**
     * The value of [attribute] without what it wears, holds and is under the effect of.
     *
     * @agent claude-opus-5-6
     */
    public fun getAttributeBaseValue(attribute: Attribute): Double

    public val isFallFlying: Boolean

    public val isDeadOrDying: Boolean

    public val isSleeping: Boolean

    /**
     * What moves it now: attributes, effects and what it wears and uses. Call on the game thread.
     */
    public fun motionTraits(): MotionTraits

    public val lastHurtByMob: LivingEntity?

    public fun hasLineOfSight(other: Entity): Boolean

    public val isSwinging: Boolean

    public fun getSwingAnimation(partialTick: Float): Float

    /**
     * Where it looks by what the server last sent; a client turns everyone else there over a few ticks.
     */
    public val serverRotation: ViewRotation get() = ViewRotation(yRot, xRot)

    public companion object {
        public const val MIN_MOVEMENT_DISTANCE: Double = 0.003
        public const val BASE_HORIZONTAL_AIR_DRAG: Float = 0.91f
        public const val BASE_VERTICAL_AIR_DRAG: Float = 0.98f
        public const val FLYING_AIR_DRAG: Float = 0.91f
        public const val ELYTRA_HORIZONTAL_AIR_DRAG: Float = 0.99f
        public const val ELYTRA_VERTICAL_AIR_DRAG: Float = 0.98f
    }
}

/**
 * Its health out of the most it can have, 0 to 1.
 *
 * @agent claude-opus-5-6
 */
internal val LivingEntity.healthShare: Float get() = health / maxHealth.coerceAtLeast(1f)

/**
 * The point in its middle that is [progress] of its height up.
 *
 * @agent claude-opus-5-6
 */
internal fun Entity.positionAt(progress: Double): Vec3 = position().add(0.0, bbHeight * progress, 0.0)

/**
 * The armour slot with the elytra, or whatever else lets it glide; null for none.
 *
 * @agent claude-opus-5-6
 */
internal fun LivingEntity.gliderSlot(): EquipmentSlot? =
    EquipmentSlot.entries.firstOrNull { it.isArmor && getItemBySlot(it).canGlideUsing(it) }

/**
 * Attacks a second with a bare hand.
 *
 * @agent claude-opus-5-6
 */
internal val LivingEntity.baseAttackSpeed: Double
    get() = if (this is Player) getAttributeBaseValue(Attributes.ATTACK_SPEED) else Attributes.DEFAULT_ATTACK_SPEED

/**
 * The walking speed of a player as fast as this: a mob's own speed is also how far it presses ahead.
 *
 * @agent claude-opus-5-6
 */
internal fun LivingEntity.walkingSpeed(traits: MotionTraits = motionTraits()): Float =
    if (this is Player) traits.walkingSpeed else traits.walkingSpeed * traits.walkingSpeed

/**
 * An item lying on the ground.
 *
 * @agent claude-opus-5-5
 */
public interface ItemEntity : Entity {
    public val item: ItemStack
}

/**
 * Arrows, pearls, rods' hooks, snowballs, rockets: whatever was shot or thrown, and by whom.
 *
 * @agent claude-opus-5-5
 */
public interface Projectile : Entity {
    public val owner: Entity?
}

/**
 * @agent claude-opus-5-5
 */
public interface ThrownEnderpearl : Projectile

/**
 * A fishing rod's hook.
 *
 * @agent claude-opus-5-5
 */
public interface FishingHook : Projectile {
    public val hookedIn: Entity?
}

/**
 * @agent claude-opus-5-5
 */
public interface AbstractArrow : Projectile

/**
 * @agent claude-opus-5-5
 */
public interface EndCrystal : Entity

/**
 * @agent claude-opus-5-5
 */
public interface MinecartTNT : Entity

/**
 * A minecart other than a TNT one.
 *
 * @agent claude-opus-5-5
 */
public interface Minecart : Entity

/**
 * @agent claude-opus-5-5
 */
public interface AbstractBoat : Entity

/**
 * A horse, donkey, mule, llama or camel.
 *
 * @agent claude-opus-5-5
 */
public interface AbstractHorse : LivingEntity {
    public fun canJump(): Boolean

    /**
     * The step height the vehicle climbs.
     */
    public fun maxUpStep(): Float
}

/**
 * @agent claude-opus-5-5
 */
public interface Camel : AbstractHorse

/**
 * An armor stand, which is living; a [isMarker] has no hitbox.
 *
 * @agent claude-sonnet-5-5
 */
public interface ArmorStand : LivingEntity {
    public val isMarker: Boolean
}
