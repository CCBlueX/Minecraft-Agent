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

package net.ccbluex.agent.skills.fight.arena

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt
import net.minecraft.core.component.DataComponents

/** @agent claude-opus-5-6 */
internal class Flights(private val arena: Arena) {

    private class Flight(
        val entity: Entity, val owner: Fighter, val gravity: Double, val drag: Double, val damage: Double,
        val land: (at: Vec3, hit: Fighter?) -> Unit,
    )

    private val flying = ArrayList<Flight>()

    fun tick() {
        for (flight in flying.toList()) advance(flight)
        flying.removeAll { it.entity.isRemoved }
    }

    private fun advance(flight: Flight) {
        val entity = flight.entity
        val from = entity.position()
        if (from.y < arena.floor - 24 || !flight.owner.isAlive) return entity.discard()
        val to = from.add(entity.deltaMovement)
        val block = arena.level.clip(
            ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, entity),
        )
        val end = block.location
        val hit = arena.fighters.filter { it.isAlive && (it !== flight.owner || entity.tickCount > 5) }
            .mapNotNull { fighter ->
                fighter.handle.boundingBox.inflate(0.3).clip(from, end).map { fighter to it }.orElse(null)
            }
            .minByOrNull { from.distanceToSqr(it.second) }
        entity.tickCount++
        when {
            hit != null -> {
                entity.setPos(hit.second)
                flight.land(hit.second.toAgent(), hit.first)
            }
            block.type == HitResult.Type.BLOCK -> flight.land(end.toAgent(), null)
            else -> {
                entity.setPos(end)
                entity.deltaMovement = entity.deltaMovement.scale(flight.drag).add(0.0, -flight.gravity, 0.0)
            }
        }
    }

    private fun launch(flight: Flight, speed: Double, lift: Float = 0f, spread: Double = 0.0172275) {
        val owner = flight.owner
        val way = owner.sentRotation.let { it.copy(xRot = it.xRot + lift) }.viewVector
        fun noise() = owner.random.nextGaussian() * spread
        val motion = Vec3(way.x + noise(), way.y + noise(), way.z + noise()).scale(speed)
        val own = owner.handle.deltaMovement
        val carried = if (owner.handle.onGround()) 0.0 else own.y
        flight.entity.setPos(owner.handle.x, owner.handle.eyeY - 0.1, owner.handle.z)
        flight.entity.setDeltaMovement(motion.x + own.x, motion.y + carried, motion.z + own.z)
        arena.level.add(flight.entity)
        flying += flight
    }

    fun shoot(shooter: Fighter, drawn: Int) {
        val inventory = shooter.handle.inventory
        val arrows = (0 until 36).map(inventory::getItem).firstOrNull { it.`is`(Items.ARROW) } ?: return
        val pull = drawn / 20.0
        val power = min(1.0, (pull * pull + pull * 2.0) / 3.0)
        if (power < 0.1) return
        val entity = Arrow(arena.level, shooter.handle, ItemStack(Items.ARROW), ItemStack(Items.BOW))
        arrows.shrink(1)
        val flight = Flight(entity, shooter, 0.05, 0.99, 2.0) { at, hit ->
            if (hit != null) {
                val damage = ceil(entity.deltaMovement.length() * 2.0)
                val crit = if (power >= 1.0) shooter.random.nextInt((damage / 2).toInt() + 2) else 0
                arena.hurt(hit, damage + crit, shooter, from = at.subtract(entity.deltaMovement.toAgent()))
            }
            entity.discard()
        }
        launch(flight, 3.0 * power)
    }

    fun throwItem(thrower: Fighter, stack: ItemStack): Boolean = when {
        stack.`is`(Items.FISHING_ROD) -> cast(thrower)
        stack.`is`(Items.ENDER_PEARL) -> pearl(thrower, stack)
        stack.`is`(Items.SNOWBALL) -> snowball(thrower, stack)
        stack.`is`(Items.SPLASH_POTION) -> potion(thrower, stack)
        stack.`is`(Items.WIND_CHARGE) -> windCharge(thrower, stack)
        else -> false
    }

    private fun cast(thrower: Fighter): Boolean {
        val out = thrower.handle.fishing
        if (out != null) {
            out.discard()
            thrower.handle.fishing = null
            return true
        }
        val shot = Shot.hook(if (thrower.isCombat1_8) Mechanics.V1_8 else Mechanics.MODERN)
        val hook = FishingHook(thrower.handle, arena.level, 0, 0)
        val flight = Flight(hook, thrower, shot.gravity, shot.drag, 0.0) { at, hit ->
            if (hit != null && thrower.isCombat1_8) {
                arena.hurt(hit, 0.0, thrower)
            }
            hook.setPos(at.toMinecraft())
            hook.setOnGround(hit == null)
            hook.discard()
        }
        launch(flight, shot.speed)
        return true
    }

    private fun pearl(thrower: Fighter, stack: ItemStack): Boolean {
        val entity = ThrownEnderpearl(arena.level, thrower.handle, stack.copyWithCount(1))
        thrower.handle.cooldowns.addCooldown(stack, 20)
        stack.shrink(1)
        launch(
            Flight(entity, thrower, 0.03, 0.99, 0.0) { _, _ ->
                thrower.teleport(entity.position().toAgent())
                entity.discard()
            },
            1.5, spread = 0.0075,
        )
        return true
    }

    private fun snowball(thrower: Fighter, stack: ItemStack): Boolean {
        val entity = Snowball(arena.level, thrower.handle, stack.copyWithCount(1))
        stack.shrink(1)
        launch(
            Flight(entity, thrower, 0.03, 0.99, 0.0) { at, hit ->
                if (hit != null && thrower.isCombat1_8) {
                    arena.hurt(hit, 0.0, thrower, from = at.subtract(entity.deltaMovement.toAgent()))
                }
                entity.discard()
            },
            1.5,
        )
        return true
    }

    private fun potion(thrower: Fighter, stack: ItemStack): Boolean {
        val contents = stack.get(DataComponents.POTION_CONTENTS) ?: return false
        val entity = ThrownSplashPotion(arena.level, thrower.handle, stack.copyWithCount(1))
        stack.shrink(1)
        launch(
            Flight(entity, thrower, 0.05, 0.99, 0.0) { at, hit ->
                splash(contents, at, hit)
                entity.discard()
            },
            0.5, lift = -20f,
        )
        return true
    }

    private fun splash(contents: PotionContents, at: Vec3, direct: Fighter?) {
        for (fighter in arena.fighters.filter(Fighter::isAlive)) {
            val distance = sqrt(fighter.player.distanceToSqr(at))
            if (distance >= 4.0) continue
            val share = if (fighter === direct) 1.0 else 1.0 - distance / 4.0
            for (effect in contents.allEffects) {
                if (effect.`is`(MobEffects.INSTANT_HEALTH)) {
                    fighter.handle.health += (share * (4 shl effect.amplifier)).toFloat()
                } else {
                    fighter.handle.addEffect(
                        MobEffectInstance(effect.effect, (share * effect.duration).toInt(), effect.amplifier),
                    )
                }
            }
        }
    }

    private fun windCharge(thrower: Fighter, stack: ItemStack): Boolean {
        val eye = thrower.player.eyePosition
        val entity = WindCharge(thrower.handle, arena.level, eye.x, eye.y, eye.z)
        thrower.handle.cooldowns.addCooldown(stack, 10)
        stack.shrink(1)
        launch(
            Flight(entity, thrower, 0.0, 1.0, 0.0) { at, hit ->
                if (hit != null && hit !== thrower) arena.hurt(hit, 1.0, thrower)
                for (near in arena.fighters.filter(Fighter::isAlive)) {
                    val distance = near.player.position().distanceTo(at) / 2.4
                    if (distance > 1.0) continue
                    arena.push(near, at, (1.0 - distance) * 1.22)
                    if (near === thrower) near.launched()
                }
                entity.discard()
            },
            1.5,
        )
        return true
    }
}
