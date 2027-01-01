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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.AbstractArrow
import net.ccbluex.agent.world.entity.AbstractBoat
import net.ccbluex.agent.world.entity.AbstractCow
import net.ccbluex.agent.world.entity.AbstractHorse
import net.ccbluex.agent.world.entity.AbstractSkeleton
import net.ccbluex.agent.world.entity.Animal
import net.ccbluex.agent.world.entity.AreaEffectCloud
import net.ccbluex.agent.world.entity.ArmorStand
import net.ccbluex.agent.world.entity.Blaze
import net.ccbluex.agent.world.entity.Camel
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
import net.ccbluex.agent.world.entity.Piglin
import net.ccbluex.agent.world.entity.PiglinBrute
import net.ccbluex.agent.world.entity.Projectile
import net.ccbluex.agent.world.entity.Rabbit
import net.ccbluex.agent.world.entity.Sheep
import net.ccbluex.agent.world.entity.Silverfish
import net.ccbluex.agent.world.entity.Spider
import net.ccbluex.agent.world.entity.ThrownEnderpearl
import net.ccbluex.agent.world.entity.Zombie
import net.ccbluex.agent.world.item.DyeColor
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.world.entity.AreaEffectCloud as McAreaEffectCloud
import net.minecraft.world.entity.Entity as McEntity
import net.minecraft.world.entity.LivingEntity as McLivingEntity
import net.minecraft.world.entity.Mob as McMob
import net.minecraft.world.entity.animal.Animal as McAnimal
import net.minecraft.world.entity.animal.camel.Camel as McCamel
import net.minecraft.world.entity.animal.cow.AbstractCow as McAbstractCow
import net.minecraft.world.entity.animal.equine.AbstractHorse as McAbstractHorse
import net.minecraft.world.entity.animal.golem.IronGolem as McIronGolem
import net.minecraft.world.entity.animal.pig.Pig as McPig
import net.minecraft.world.entity.animal.rabbit.Rabbit as McRabbit
import net.minecraft.world.entity.animal.sheep.Sheep as McSheep
import net.minecraft.world.entity.boss.enderdragon.EndCrystal as McEndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon as McEnderDragon
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase as McDragonPhase
import net.minecraft.world.entity.decoration.ArmorStand as McArmorStand
import net.minecraft.world.entity.item.ItemEntity as McItemEntity
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.entity.monster.Creeper as McCreeper
import net.minecraft.world.entity.monster.Enderman as McEnderman
import net.minecraft.world.entity.monster.Enemy as McEnemy
import net.minecraft.world.entity.monster.Ghast as McGhast
import net.minecraft.world.entity.monster.Monster as McMonster
import net.minecraft.world.entity.monster.Silverfish as McSilverfish
import net.minecraft.world.entity.monster.piglin.Piglin as McPiglin
import net.minecraft.world.entity.monster.piglin.PiglinArmPose as McPiglinArmPose
import net.minecraft.world.entity.monster.piglin.PiglinBrute as McPiglinBrute
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton as McAbstractSkeleton
import net.minecraft.world.entity.monster.spider.Spider as McSpider
import net.minecraft.world.entity.monster.zombie.Zombie as McZombie
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.entity.projectile.EyeOfEnder as McEyeOfEnder
import net.minecraft.world.entity.projectile.FishingHook as McFishingHook
import net.minecraft.world.entity.projectile.Projectile as McProjectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow as McAbstractArrow
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball as McLargeFireball
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl as McThrownEnderpearl
import net.minecraft.world.entity.vehicle.boat.AbstractBoat as McAbstractBoat
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart as McAbstractMinecart
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT as McMinecartTNT

private class ItemEntityView(override val handle: McItemEntity) : EntityView(handle), ItemEntity {
    override val item: ItemStack get() = handle.item.toAgent()
}

private open class ProjectileView(override val handle: McProjectile) : EntityView(handle), Projectile {
    override val owner: Entity? get() = handle.owner?.toAgent()
}

private class ThrownEnderpearlView(handle: McThrownEnderpearl) : ProjectileView(handle), ThrownEnderpearl

private class AbstractArrowView(handle: McAbstractArrow) : ProjectileView(handle), AbstractArrow

private class LargeFireballView(handle: McLargeFireball) : ProjectileView(handle), LargeFireball

private class FishingHookView(override val handle: McFishingHook) : ProjectileView(handle), FishingHook {
    override val hookedIn: Entity? get() = handle.hookedIn?.toAgent()
}

private class EndCrystalView(handle: McEndCrystal) : EntityView(handle), EndCrystal

private class EyeOfEnderView(handle: McEyeOfEnder) : EntityView(handle), EyeOfEnder

private class AreaEffectCloudView(override val handle: McAreaEffectCloud) : EntityView(handle), AreaEffectCloud {
    override val radius: Float get() = handle.radius
}

private class BlazeView(override val handle: McBlaze) : MonsterView(handle), Blaze {
    override val isCharged: Boolean get() = handle.isOnFire
}

private class PiglinView(override val handle: McPiglin) : MonsterView(handle), Piglin {
    override val isBaby: Boolean get() = handle.isBaby
    override val isAdmiring: Boolean get() = handle.armPose == McPiglinArmPose.ADMIRING_ITEM
}

private class PiglinBruteView(handle: McPiglinBrute) : MonsterView(handle), PiglinBrute

private class IronGolemView(handle: McIronGolem) : MobView(handle), IronGolem

private class GhastView(handle: McGhast) : EnemyView(handle), Ghast

private class SilverfishView(handle: McSilverfish) : MonsterView(handle), Silverfish

private class EnderDragonView(override val handle: McEnderDragon) : EnemyView(handle), EnderDragon {
    override val headPosition: Vec3 get() = handle.head.position().toAgent()
    override val headBoundingBox: AABB get() = handle.head.boundingBox.toAgent()
    override val isSitting: Boolean get() = handle.phaseManager.currentPhase.isSitting
    override val phase: DragonPhase get() = toDragonPhase(handle.phaseManager.currentPhase.phase)
    override val fightOrigin: BlockPos? get() = handle.fightOrigin?.toAgent()
}

private fun toDragonPhase(phase: McDragonPhase<*>): DragonPhase = when (phase) {
    McDragonPhase.HOLDING_PATTERN -> DragonPhase.HOLDING_PATTERN
    McDragonPhase.STRAFE_PLAYER -> DragonPhase.STRAFE_PLAYER
    McDragonPhase.LANDING_APPROACH -> DragonPhase.LANDING_APPROACH
    McDragonPhase.LANDING -> DragonPhase.LANDING
    McDragonPhase.TAKEOFF -> DragonPhase.TAKEOFF
    McDragonPhase.SITTING_FLAMING -> DragonPhase.SITTING_FLAMING
    McDragonPhase.SITTING_SCANNING -> DragonPhase.SITTING_SCANNING
    McDragonPhase.SITTING_ATTACKING -> DragonPhase.SITTING_ATTACKING
    McDragonPhase.CHARGING_PLAYER -> DragonPhase.CHARGING_PLAYER
    McDragonPhase.DYING -> DragonPhase.DYING
    else -> DragonPhase.HOVERING
}

private class MinecartTNTView(handle: McMinecartTNT) : EntityView(handle), MinecartTNT

private class MinecartView(handle: McAbstractMinecart) : EntityView(handle), Minecart

private class AbstractBoatView(handle: McAbstractBoat) : EntityView(handle), AbstractBoat

private open class AbstractHorseView(override val handle: McAbstractHorse) : LivingEntityView(handle), AbstractHorse {
    override fun canJump(): Boolean = handle.canJump()

    override fun maxUpStep(): Float = handle.maxUpStep()
}

private class CamelView(handle: McCamel) : AbstractHorseView(handle), Camel

private open class MobView(override val handle: McMob) : LivingEntityView(handle), Mob {
    override val isLeashed: Boolean get() = handle.isLeashed
}

private open class EnemyView(handle: McMob) : MobView(handle), Enemy

private open class MonsterView(handle: McMonster) : EnemyView(handle), Monster

private class CreeperView(handle: McCreeper) : MonsterView(handle), Creeper

private class EndermanView(override val handle: McEnderman) : MonsterView(handle), Enderman {
    override val isCreepy: Boolean get() = handle.isCreepy
}

private class SpiderView(handle: McSpider) : MonsterView(handle), Spider

private class ZombieView(handle: McZombie) : MonsterView(handle), Zombie

private class SkeletonView(handle: McAbstractSkeleton) : MonsterView(handle), AbstractSkeleton

private open class AnimalView(override val handle: McAnimal) : MobView(handle), Animal {
    override val isBaby: Boolean get() = handle.isBaby
}

private class SheepView(override val handle: McSheep) : AnimalView(handle), Sheep {
    override val isSheared: Boolean get() = handle.isSheared
    override val color: DyeColor get() = DyeColor.valueOf(handle.color.name)
}

private class PigView(handle: McPig) : AnimalView(handle), Pig

private class CowView(handle: McAbstractCow) : AnimalView(handle), AbstractCow

private class RabbitView(handle: McRabbit) : AnimalView(handle), Rabbit

private class ArmorStandView(override val handle: McArmorStand) : LivingEntityView(handle), ArmorStand {
    override val isMarker: Boolean get() = handle.isMarker
}

/**
 * Selects the most specific [Entity] wrapper for [entity].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun createEntityView(entity: McEntity): Entity = when {
    entity is McPlayer -> PlayerView(entity)
    entity is McArmorStand -> ArmorStandView(entity)
    entity is McCamel -> CamelView(entity)
    entity is McAbstractHorse -> AbstractHorseView(entity)
    entity is McSheep -> SheepView(entity)
    entity is McPig -> PigView(entity)
    entity is McAbstractCow -> CowView(entity)
    entity is McRabbit -> RabbitView(entity)
    entity is McAnimal -> AnimalView(entity)
    entity is McCreeper -> CreeperView(entity)
    entity is McEnderman -> EndermanView(entity)
    entity is McBlaze -> BlazeView(entity)
    entity is McPiglin -> PiglinView(entity)
    entity is McPiglinBrute -> PiglinBruteView(entity)
    entity is McIronGolem -> IronGolemView(entity)
    entity is McGhast -> GhastView(entity)
    entity is McSilverfish -> SilverfishView(entity)
    entity is McSpider -> SpiderView(entity)
    entity is McZombie -> ZombieView(entity)
    entity is McAbstractSkeleton -> SkeletonView(entity)
    entity is McMonster -> MonsterView(entity)
    entity is McEnderDragon -> EnderDragonView(entity)
    entity is McEnemy && entity is McMob -> EnemyView(entity)
    entity is McMob -> MobView(entity)
    entity is McLivingEntity -> LivingEntityView(entity)
    entity is McItemEntity -> ItemEntityView(entity)
    entity is McEyeOfEnder -> EyeOfEnderView(entity)
    entity is McAreaEffectCloud -> AreaEffectCloudView(entity)
    entity is McThrownEnderpearl -> ThrownEnderpearlView(entity)
    entity is McFishingHook -> FishingHookView(entity)
    entity is McAbstractArrow -> AbstractArrowView(entity)
    entity is McLargeFireball -> LargeFireballView(entity)
    entity is McProjectile -> ProjectileView(entity)
    entity is McEndCrystal -> EndCrystalView(entity)
    entity is McMinecartTNT -> MinecartTNTView(entity)
    entity is McAbstractMinecart -> MinecartView(entity)
    entity is McAbstractBoat -> AbstractBoatView(entity)
    else -> EntityView(entity)
}
