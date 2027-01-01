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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.AbstractArrow
import net.ccbluex.agent.world.entity.AbstractBoat
import net.ccbluex.agent.world.entity.AbstractCow
import net.ccbluex.agent.world.entity.AbstractHorse
import net.ccbluex.agent.world.entity.AbstractSkeleton
import net.ccbluex.agent.world.entity.Animal
import net.ccbluex.agent.world.entity.ArmorStand
import net.ccbluex.agent.world.entity.Blaze
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Enderman
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EyeOfEnder
import net.ccbluex.agent.world.entity.FishingHook
import net.ccbluex.agent.world.entity.Ghast
import net.ccbluex.agent.world.entity.IronGolem
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.LargeFireball
import net.ccbluex.agent.world.entity.Minecart
import net.ccbluex.agent.world.entity.MinecartTNT
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.entity.Monster
import net.ccbluex.agent.world.entity.Pig
import net.ccbluex.agent.world.entity.Projectile
import net.ccbluex.agent.world.entity.Rabbit
import net.ccbluex.agent.world.entity.Sheep
import net.ccbluex.agent.world.entity.Silverfish
import net.ccbluex.agent.world.entity.Spider
import net.ccbluex.agent.world.entity.ThrownEnderpearl
import net.ccbluex.agent.world.entity.Zombie
import net.ccbluex.agent.world.item.DyeColor
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.server.v1_8_R3.EntityAnimal
import net.minecraft.server.v1_8_R3.EntityArmorStand
import net.minecraft.server.v1_8_R3.EntityArrow
import net.minecraft.server.v1_8_R3.EntityBlaze
import net.minecraft.server.v1_8_R3.EntityBoat
import net.minecraft.server.v1_8_R3.EntityCow
import net.minecraft.server.v1_8_R3.EntityCreeper
import net.minecraft.server.v1_8_R3.EntityEnderCrystal
import net.minecraft.server.v1_8_R3.EntityEnderDragon
import net.minecraft.server.v1_8_R3.EntityEnderPearl
import net.minecraft.server.v1_8_R3.EntityEnderSignal
import net.minecraft.server.v1_8_R3.EntityEnderman
import net.minecraft.server.v1_8_R3.EntityFishingHook
import net.minecraft.server.v1_8_R3.EntityGhast
import net.minecraft.server.v1_8_R3.EntityHorse
import net.minecraft.server.v1_8_R3.EntityHuman
import net.minecraft.server.v1_8_R3.EntityInsentient
import net.minecraft.server.v1_8_R3.EntityIronGolem
import net.minecraft.server.v1_8_R3.EntityItem
import net.minecraft.server.v1_8_R3.EntityLargeFireball
import net.minecraft.server.v1_8_R3.EntityLiving
import net.minecraft.server.v1_8_R3.EntityMinecartAbstract
import net.minecraft.server.v1_8_R3.EntityMinecartTNT
import net.minecraft.server.v1_8_R3.EntityMonster
import net.minecraft.server.v1_8_R3.EntityPig
import net.minecraft.server.v1_8_R3.EntityProjectile
import net.minecraft.server.v1_8_R3.EntityRabbit
import net.minecraft.server.v1_8_R3.EntitySheep
import net.minecraft.server.v1_8_R3.EntitySilverfish
import net.minecraft.server.v1_8_R3.EntitySkeleton
import net.minecraft.server.v1_8_R3.EntitySpider
import net.minecraft.server.v1_8_R3.EntityZombie
import net.minecraft.server.v1_8_R3.EnumColor
import net.minecraft.server.v1_8_R3.IMonster
import net.minecraft.server.v1_8_R3.Entity as McEntity

private class ArmorStandView(override val handle: EntityArmorStand) : LivingEntityView(handle), ArmorStand {
    override val isMarker: Boolean get() = handle.s()
}

private class AbstractHorseView(override val handle: EntityHorse) : LivingEntityView(handle), AbstractHorse {
    override fun canJump(): Boolean = handle.cG()
    override fun maxUpStep(): Float = handle.S
}

private open class MobView(override val handle: EntityInsentient) : LivingEntityView(handle), Mob {
    override val isLeashed: Boolean get() = handle.cc()
}

private open class EnemyView(handle: EntityInsentient) : MobView(handle), Enemy

private open class MonsterView(handle: EntityMonster) : EnemyView(handle), Monster

private class CreeperView(handle: EntityCreeper) : MonsterView(handle), Creeper

private class EndermanView(override val handle: EntityEnderman) : MonsterView(handle), Enderman {
    override val isCreepy: Boolean get() = handle.co()
}

private class SpiderView(handle: EntitySpider) : MonsterView(handle), Spider

private class ZombieView(handle: EntityZombie) : MonsterView(handle), Zombie

private class SkeletonView(handle: EntitySkeleton) : MonsterView(handle), AbstractSkeleton

private open class AnimalView(override val handle: EntityAnimal) : MobView(handle), Animal {
    override val isBaby: Boolean get() = handle.isBaby
}

private class SheepView(override val handle: EntitySheep) : AnimalView(handle), Sheep {
    override val isSheared: Boolean get() = handle.isSheared
    override val color: DyeColor
        get() = if (handle.color == EnumColor.SILVER) DyeColor.LIGHT_GRAY else DyeColor.valueOf(handle.color.name)
}

private class PigView(handle: EntityPig) : AnimalView(handle), Pig

private class CowView(handle: EntityCow) : AnimalView(handle), AbstractCow

private class RabbitView(handle: EntityRabbit) : AnimalView(handle), Rabbit

private class ItemEntityView(override val handle: EntityItem) : EntityView(handle), ItemEntity {
    override val item: ItemStack get() = StackView.of(handle.itemStack)
}

private class ThrownEnderpearlView(handle: EntityEnderPearl) : EntityView(handle), ThrownEnderpearl {
    override val owner: Entity? get() = (handle as EntityEnderPearl).shooter?.let(EntityView::view)
}

private class FishingHookView(handle: EntityFishingHook) : EntityView(handle), FishingHook {
    override val owner: Entity? get() = (handle as EntityFishingHook).owner?.let(EntityView::view)
    override val hookedIn: Entity? get() = (handle as EntityFishingHook).hooked?.let(EntityView::view)
}

private class AbstractArrowView(handle: EntityArrow) : EntityView(handle), AbstractArrow {
    override val owner: Entity? get() = (handle as EntityArrow).shooter?.let(EntityView::view)
}

private class LargeFireballView(handle: EntityLargeFireball) : EntityView(handle), LargeFireball {
    override val owner: Entity? get() = (handle as EntityLargeFireball).shooter?.let(EntityView::view)
}

private class ProjectileView(handle: EntityProjectile) : EntityView(handle), Projectile {
    override val owner: Entity? get() = (handle as EntityProjectile).shooter?.let(EntityView::view)
}

private class EndCrystalView(handle: EntityEnderCrystal) : EntityView(handle), EndCrystal

private class EyeOfEnderView(handle: EntityEnderSignal) : EntityView(handle), EyeOfEnder

private class BlazeView(override val handle: EntityBlaze) : MonsterView(handle), Blaze {
    override val isCharged: Boolean get() = handle.isBurning
}

private class IronGolemView(handle: EntityIronGolem) : MobView(handle), IronGolem

private class GhastView(handle: EntityGhast) : EnemyView(handle), Ghast

private class SilverfishView(handle: EntitySilverfish) : MonsterView(handle), Silverfish

private class EnderDragonView(override val handle: EntityEnderDragon) : EnemyView(handle), EnderDragon {
    override val headPosition: Vec3
        get() = handle.bn?.let { Vec3(it.locX, it.locY, it.locZ) } ?: position()
    override val headBoundingBox: AABB
        get() = handle.bn?.boundingBox?.let { AABB(it.a, it.b, it.c, it.d, it.e, it.f) } ?: boundingBox
    override val isSitting: Boolean get() = false
    override val phase: DragonPhase get() = DragonPhase.HOLDING_PATTERN
    override val fightOrigin: BlockPos? get() = null
}

private class MinecartTNTView(handle: EntityMinecartTNT) : EntityView(handle), MinecartTNT

private class MinecartView(handle: EntityMinecartAbstract) : EntityView(handle), Minecart

private class AbstractBoatView(handle: EntityBoat) : EntityView(handle), AbstractBoat

/**
 * Selects the most specific 1.8 [EntityView] wrapper for [entity].
 *
 * @agent gemini-4-neon
 */
internal fun createEntityView(entity: McEntity): EntityView = when {
    entity is EntityHuman -> PlayerView(entity)
    entity is EntityArmorStand -> ArmorStandView(entity)
    entity is EntityHorse -> AbstractHorseView(entity)
    entity is EntitySheep -> SheepView(entity)
    entity is EntityPig -> PigView(entity)
    entity is EntityCow -> CowView(entity)
    entity is EntityRabbit -> RabbitView(entity)
    entity is EntityAnimal -> AnimalView(entity)
    entity is EntityCreeper -> CreeperView(entity)
    entity is EntityEnderman -> EndermanView(entity)
    entity is EntityBlaze -> BlazeView(entity)
    entity is EntityIronGolem -> IronGolemView(entity)
    entity is EntityGhast -> GhastView(entity)
    entity is EntitySilverfish -> SilverfishView(entity)
    entity is EntitySpider -> SpiderView(entity)
    entity is EntityZombie -> ZombieView(entity)
    entity is EntitySkeleton -> SkeletonView(entity)
    entity is EntityMonster -> MonsterView(entity)
    entity is EntityEnderDragon -> EnderDragonView(entity)
    entity is IMonster && entity is EntityInsentient -> EnemyView(entity)
    entity is EntityInsentient -> MobView(entity)
    entity is EntityLiving -> LivingEntityView(entity)
    entity is EntityItem -> ItemEntityView(entity)
    entity is EntityEnderSignal -> EyeOfEnderView(entity)
    entity is EntityEnderPearl -> ThrownEnderpearlView(entity)
    entity is EntityFishingHook -> FishingHookView(entity)
    entity is EntityArrow -> AbstractArrowView(entity)
    entity is EntityLargeFireball -> LargeFireballView(entity)
    entity is EntityProjectile -> ProjectileView(entity)
    entity is EntityEnderCrystal -> EndCrystalView(entity)
    entity is EntityMinecartTNT -> MinecartTNTView(entity)
    entity is EntityMinecartAbstract -> MinecartView(entity)
    entity is EntityBoat -> AbstractBoatView(entity)
    else -> EntityView(entity)
}
