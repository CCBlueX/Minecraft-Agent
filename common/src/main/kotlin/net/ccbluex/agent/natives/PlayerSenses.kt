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

package net.ccbluex.agent.natives

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.world.entity.Animal
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.Projectile
import net.ccbluex.agent.world.entity.Sheep
import net.ccbluex.agent.world.entity.baseAttackSpeed
import net.ccbluex.agent.world.entity.walkingSpeed
import net.ccbluex.agent.world.item.ItemStack
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT
import kotlin.math.roundToInt

/**
 * What a player of the library has and sees: its own state, its inventory and the entities around it.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class PlayerSenses(registry: BlockRegistry) {
    private val catalog = registry.catalog
    private val stacks = ItemStackBuffer(catalog)
    private val entities = RecordBuffer(ENTITY)
    private val vitals = Arena.ofAuto().allocate(VITALS, Int.SIZE_BYTES.toLong())
    internal val segment: MemorySegment =
        create(Arena.ofAuto(), FREE) { out -> NEW.invoke(catalog.segment, out) }

    /**
     * Replaces everything shown before with [player] and the entities [near] it, where they are or [isAsSent], where
     * the server last had them.
     */
    public fun show(player: Player, near: Iterable<Entity>, isAsSent: Boolean = false) {
        stacks.clear()
        entities.clear()
        val inventory = player.inventory
        val attackSpeed = player.baseAttackSpeed
        stacks.attackSpeed = attackSpeed
        for (slot in 0..Inventory.SLOT_OFFHAND) stacks.add(inventory.getItem(slot))
        write(player)
        for (entity in near) {
            stacks.attackSpeed = attackSpeed
            write(entity, entities.add(), isAsSent)
        }
        NativeLibrary.check(
            SHOW.invoke(
                segment, vitals, inventory.selectedSlot, entities.segment, entities.count,
                stacks.stacks.segment, stacks.stacks.count, stacks.components.segment, stacks.components.count,
                stacks.enchantments.segment, stacks.enchantments.count, stacks.effects.segment, stacks.effects.count,
            ) as Int,
        )
    }

    private fun write(player: Player) {
        val attacker = player.lastHurtByMob
        vitals.set(JAVA_FLOAT, 0, player.health)
        vitals.set(JAVA_FLOAT, 4, player.maxHealth)
        vitals.set(JAVA_FLOAT, 8, player.absorptionAmount)
        vitals.set(JAVA_INT, 12, attacker?.id ?: 0)
        stacks.add(player.activeEffects, vitals, 16)
        vitals.set(JAVA_BYTE, 24, byte(attacker != null))
        vitals.set(JAVA_BYTE, 25, player.foodData.foodLevel.toByte())
        vitals.set(JAVA_BYTE, 26, player.hurtTime.toByte())
        vitals.set(JAVA_BYTE, 27, byte(player.isSleeping))
        val environment = player.level().environment(player.blockPosition())
        vitals.set(JAVA_BYTE, 28, byte(player.level().isDarkOutside))
        vitals.set(JAVA_BYTE, 29, byte(environment.canSleep))
        vitals.set(JAVA_BYTE, 30, byte(environment.respawnAnchorWorks))
        vitals.set(JAVA_BYTE, 31, byte(environment.waterEvaporates))
        vitals.set(JAVA_INT, 32, player.level().dayTicks)
    }

    private fun write(entity: Entity, offset: Long, isAsSent: Boolean) {
        val to = entities.segment
        val owner = (entity as? Projectile)?.owner
        val item = (entity as? ItemEntity)?.item
        val pos = if (isAsSent) entity.serverPosition else entity.position()
        val sent = (entity as? Player)?.takeIf { isAsSent }?.serverRotation
        val rotation = sent ?: ViewRotation(entity.yRot, entity.xRot)
        val box = entity.boundingBox.move(pos.subtract(entity.position()))
        write(pos, to, offset)
        write(entity.deltaMovement, to, offset + 24)
        write(Vec3(box.minX, box.minY, box.minZ), to, offset + 48)
        write(Vec3(box.maxX, box.maxY, box.maxZ), to, offset + 72)
        to.set(JAVA_FLOAT, offset + 96, rotation.yRot)
        to.set(JAVA_FLOAT, offset + 100, rotation.xRot)
        to.set(JAVA_INT, offset + 104, entity.id)
        to.set(JAVA_INT, offset + 108, owner?.id ?: 0)
        to.set(JAVA_INT, offset + 112, item?.let(stacks::add) ?: 0)
        to.set(JAVA_SHORT, offset + 116, catalog.kindOf(entity.typeId).toShort())
        to.set(JAVA_BYTE, offset + 118, byte(owner != null))
        to.set(JAVA_BYTE, offset + 119, byte(item != null))
        to.set(JAVA_BYTE, offset + 120, byte(entity.onGround()))
        to.set(JAVA_BYTE, offset + 121, byte(entity.customName != null))
        to.set(JAVA_BYTE, offset + 122, byte(entity is LivingEntity))
        to.set(JAVA_FLOAT, offset + 124, entity.eyeHeight)
        if (entity is LivingEntity) write(entity, to, offset + LIVING)
    }

    private fun write(living: LivingEntity, to: MemorySegment, offset: Long) {
        val player = living as? Player
        val sheep = living as? Sheep
        val traits = living.motionTraits()
        to.set(JAVA_DOUBLE, offset, traits.gravity)
        to.set(JAVA_DOUBLE, offset + 8, traits.effectiveGravity(0.0))
        to.set(JAVA_FLOAT, offset + 16, living.health)
        to.set(JAVA_FLOAT, offset + 20, living.maxHealth)
        to.set(JAVA_FLOAT, offset + 24, living.absorptionAmount)
        to.set(JAVA_INT, offset + 28, stacks.stacks.count)
        stacks.attackSpeed = living.baseAttackSpeed
        EQUIPMENT.forEach { stacks.add(living.getItemBySlot(it)) }
        stacks.add(living.activeEffects, to, offset + 32)
        to.set(JAVA_FLOAT, offset + 40, living.minAttackReach.toFloat())
        to.set(JAVA_FLOAT, offset + 44, living.maxAttackReach.toFloat())
        to.set(JAVA_FLOAT, offset + 48, traits.jumpPower.toFloat())
        to.set(JAVA_FLOAT, offset + 52, traits.stepHeight)
        to.set(JAVA_FLOAT, offset + 56, living.walkingSpeed(traits))
        to.set(JAVA_FLOAT, offset + 60, traits.verticalDrag)
        to.set(JAVA_BYTE, offset + 64, living.hurtTime.toByte())
        to.set(JAVA_BYTE, offset + 65, usedHand(living))
        to.set(JAVA_BYTE, offset + 66, byte(player?.isShiftKeyDown == true))
        to.set(JAVA_BYTE, offset + 67, byte(player?.isSprinting == true))
        val swing = if (living.isSwinging) 1 - living.getSwingAnimation(0f) else 0f
        to.set(JAVA_BYTE, offset + 68, (swing * SWING_TICKS).roundToInt().toByte())
        to.set(JAVA_BYTE, offset + 69, ((living as? Creeper)?.swell ?: 0).toByte())
        to.set(JAVA_BYTE, offset + 70, byte((living as? Animal)?.isBaby == true))
        to.set(JAVA_BYTE, offset + 71, byte(sheep?.isSheared == true))
        to.set(JAVA_SHORT, offset + 72, (traits.levitation?.plus(1) ?: 0).toShort())
        to.set(JAVA_BYTE, offset + 74, (sheep?.color?.ordinal ?: NO_COLOR).toByte())
        to.set(JAVA_BYTE, offset + 75, byte(living is Enemy && !living.isNeutral))
        to.set(JAVA_BYTE, offset + 76, byte(living.isBlocking))
    }

    private fun write(vector: Vec3, to: MemorySegment, offset: Long) {
        to.set(JAVA_DOUBLE, offset, vector.x)
        to.set(JAVA_DOUBLE, offset + 8, vector.y)
        to.set(JAVA_DOUBLE, offset + 16, vector.z)
    }

    /**
     * 0 for an entity that uses nothing, 1 for its main hand, 2 for its off hand.
     */
    private fun usedHand(living: LivingEntity): Byte {
        if (!living.isUsingItem) return 0
        val used = living.useItem
        val isOff = ItemStack.matches(used, living.offhandItem) && !ItemStack.matches(used, living.mainHandItem)
        return if (isOff) 2 else 1
    }

    /**
     * What the library knows, as text.
     */
    override fun toString(): String {
        val length = NativeLibrary.check(TEXT.invoke(segment, MemorySegment.NULL, 0) as Int)
        val text = ByteArray(length)
        NativeLibrary.check(TEXT.invoke(segment, MemorySegment.ofArray(text), length) as Int)
        return text.decodeToString()
    }

    private companion object {
        const val VITALS = 36L
        const val LIVING = 128L
        const val ENTITY = 208L
        const val SWING_TICKS = 6
        const val NO_COLOR = 255
        val EQUIPMENT = listOf(
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.MAINHAND,
            EquipmentSlot.OFFHAND,
        )
        val NEW = NativeLibrary.function("ma_senses_new", ADDRESS, ADDRESS)
        val FREE = NativeLibrary.function("ma_senses_free", ADDRESS)
        val TEXT = NativeLibrary.critical("ma_senses_text", ADDRESS, ADDRESS, JAVA_INT)
        val SHOW = NativeLibrary.function(
            "ma_senses_show", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT,
            ADDRESS, JAVA_INT, ADDRESS, JAVA_INT,
        )
    }
}
