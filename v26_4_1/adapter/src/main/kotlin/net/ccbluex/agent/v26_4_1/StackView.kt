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
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffectInstance
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.FoodProperties
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.UseEffects
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.util.RandomSource
import net.minecraft.world.effect.MobEffectCategory
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeInstance
import net.minecraft.world.item.CrossbowItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect
import net.minecraft.world.item.consume_effects.TeleportRandomlyConsumeEffect
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents
import net.minecraft.world.item.enchantment.EnchantmentHelper
import org.apache.commons.lang3.mutable.MutableFloat
import java.util.concurrent.ConcurrentHashMap
import net.minecraft.world.effect.MobEffect as McMobEffect
import net.minecraft.world.entity.ai.attributes.Attribute as McAttribute
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * A stack of the game as the agents see it; it shows later changes to [handle], as the game's stack does.
 *
 * @agent claude-opus-5-5
 */
internal class StackView(val handle: McItemStack) : ItemStack() {

    override val item: Item get() = handle.item.toAgent()
    override val count: Int get() = handle.count
    override val maxStackSize: Int get() = handle.maxStackSize
    override val damageValue: Int get() = handle.damageValue
    override val maxDamage: Int get() = handle.maxDamage
    override val isDamageableItem: Boolean get() = handle.isDamageableItem
    override val isEmpty: Boolean get() = handle.isEmpty

    /**
     * @agent gemini-4-neon
     */
    override fun copy(): ItemStack = handle.copy().toAgent()

    override fun getDestroySpeed(state: BlockState): Float = handle.getDestroySpeed(state.toMinecraft())

    override fun isCorrectToolForDrops(state: BlockState): Boolean = handle.isCorrectToolForDrops(state.toMinecraft())

    override val isTool: Boolean get() = handle.has(DataComponents.TOOL)
    override val canDestroyInCreative: Boolean
        get() = handle.get(DataComponents.TOOL)?.canDestroyBlocksInCreative() != false

    override fun isToolCorrectForDrops(state: BlockState): Boolean =
        handle.get(DataComponents.TOOL)?.isCorrectForDrops(state.toMinecraft()) == true

    /** @agent claude-opus-5-6 */
    override fun getEnchantmentLevel(enchantment: Enchantment): Int = enchantments[enchantment] ?: 0

    override val enchantments: Map<Enchantment, Int> get() = handle.enchantmentLevels()

    override val food: FoodProperties?
        get() = handle.get(DataComponents.FOOD)?.takeIf { handle.has(DataComponents.CONSUMABLE) }?.let {
            FoodProperties(it.nutrition(), it.saturation(), it.canAlwaysEat())
        }

    override val potionEffects: List<MobEffectInstance>?
        get() = handle.get(DataComponents.POTION_CONTENTS)?.allEffects?.map {
            MobEffectInstance(MobEffect.of(it.effect.id), it.duration, it.amplifier)
        }

    /** @agent claude-opus-5-6 */
    override fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double {
        val instance = AttributeInstance(attribute.toMinecraft()) {}
        instance.baseValue = base
        handle.forEachModifier(slot.toMinecraft()) { holder, modifier ->
            if (holder == instance.attribute) instance.addOrUpdateTransientModifier(modifier)
        }
        return instance.value
    }

    override val equipmentSlot: EquipmentSlot? get() = handle.get(DataComponents.EQUIPPABLE)?.slot()?.toAgent()

    override val useEffects: UseEffects
        get() = handle.get(DataComponents.USE_EFFECTS)?.let { UseEffects(it.canSprint(), it.speedMultiplier()) }
            ?: UseEffects.DEFAULT

    override val consumeTicks: Int get() = handle.get(DataComponents.CONSUMABLE)?.consumeTicks() ?: 0

    override val isHarmful: Boolean
        get() {
            val effects = handle.get(DataComponents.CONSUMABLE)?.onConsumeEffects().orEmpty()
            val stew = handle.get(DataComponents.SUSPICIOUS_STEW_EFFECTS)?.effects().orEmpty()
            return stew.any { it.effect.value().category == MobEffectCategory.HARMFUL } || effects.any { effect ->
                effect is TeleportRandomlyConsumeEffect || effect is ApplyStatusEffectsConsumeEffect &&
                    effect.effects.any { it.effect.value().category == MobEffectCategory.HARMFUL }
            }
        }

    override val isHealing: Boolean
        get() = handle.get(DataComponents.FOOD)?.canAlwaysEat() != false &&
            handle.get(DataComponents.CONSUMABLE)?.onConsumeEffects().orEmpty().any { effect ->
                effect is ApplyStatusEffectsConsumeEffect && effect.effects.any { it.effect in HEALING }
            }

    override val attackDamage: Float
        get() {
            var damage = computeAttribute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND).toFloat()
            for (enchantment in handle.enchantments.entrySet()) {
                for (effect in enchantment.key.value().getEffects(EnchantmentEffectComponents.DAMAGE)) {
                    if (effect.requirements.isEmpty) {
                        damage = effect.effect.process(enchantment.intValue, random, damage)
                    }
                }
            }
            return if (damage > 1f || isPiercing) damage else 0f
        }

    override val minimumAttackCharge: Float get() = handle.getOrDefault(DataComponents.MINIMUM_ATTACK_CHARGE, 0f)

    override val isPiercing: Boolean get() = handle.has(DataComponents.PIERCING_WEAPON)
    override val isKinetic: Boolean get() = handle.has(DataComponents.KINETIC_WEAPON)

    override val disableBlockingTicks: Int
        get() = Math.round((handle.get(DataComponents.WEAPON)?.disableBlockingForSeconds() ?: 0f) * 20f)

    override val blocksAttacks: Boolean get() = handle.has(DataComponents.BLOCKS_ATTACKS)

    override val disableCooldownScale: Float
        get() = handle.get(DataComponents.BLOCKS_ATTACKS)?.disableCooldownScale() ?: 0f

    override val protectsFromDeath: Boolean get() = handle.has(DataComponents.DEATH_PROTECTION)

    override val chargeTicks: Int
        get() {
            if (handle.item !is CrossbowItem) return 0
            val seconds = MutableFloat(1.25f)
            handle.enchantments.entrySet().forEach {
                it.key.value().modifyCrossbowChargeTime(random, it.intValue, seconds)
            }
            return (maxOf(0f, seconds.toFloat()) * 20f).toInt()
        }

    override val chargedProjectiles: List<ItemStack>
        get() = handle.get(DataComponents.CHARGED_PROJECTILES)?.itemCopies()?.map { it.toAgent() }?.toList().orEmpty()

    override val burnTicks: Int get() = fuelTicks(handle)

    override val canThrow: Boolean
        get() = handle.item is TridentItem && !handle.nextDamageWillBreak() &&
            !EnchantmentHelper.has(handle, EnchantmentEffectComponents.TRIDENT_SPIN_ATTACK_STRENGTH)

    override val fireworkFlightDuration: Int? get() = handle.get(DataComponents.FIREWORKS)?.flightDuration()

    override val dyedColor: Int? get() = handle.get(DataComponents.DYED_COLOR)?.rgb()

    override fun canGlideUsing(slot: EquipmentSlot): Boolean = LivingEntity.canGlideUsing(handle, slot.toMinecraft())

    override fun sameData(other: ItemStack): Boolean =
        McItemStack.isSameItemSameComponents(handle, other.toMinecraft())

    override fun equals(other: Any?): Boolean = other is StackView && other.handle === handle

    override fun hashCode(): Int = System.identityHashCode(handle)

    private companion object {
        val random: RandomSource = RandomSource.createThreadSafe()
        val HEALING = setOf(MobEffects.REGENERATION, MobEffects.ABSORPTION, MobEffects.INSTANT_HEALTH)
    }
}

/**
 * The game's stack behind [this]; a copy for stacks the game did not make, which only the empty stack is.
 *
 * @agent claude-opus-5-5
 */
public fun ItemStack.toMinecraft(): McItemStack = (this as? StackView)?.handle ?: McItemStack.EMPTY

/**
 * @agent claude-opus-5-5
 */
public fun McItemStack.toAgent(): ItemStack = if (isEmpty) ItemStack.EMPTY else StackView(this)

@Volatile
private var fuelTicks: (McItemStack) -> Int = { 0 }

/**
 * How many ticks of smelting a fuel is good for that burns for [ticks] and makes a furnace [speed] times as fast.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun burnTicks(ticks: Int, speed: Float): Int = if (speed > 0f) (ticks * speed).toInt() else ticks

/**
 * From now on one of a stack is good for as many ticks of smelting as [burnTicks] says.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun defineFuels(burnTicks: (McItemStack) -> Int) {
    fuelTicks = burnTicks
}

/**
 * The registry id of the value behind this holder, such as `minecraft:sharpness`.
 *
 * @agent claude-opus-5-5
 */
internal val Holder<*>.id: String
    get() = unwrapKey().orElseThrow().identifier().toString()

private val attributes = ConcurrentHashMap<Attribute, Holder<McAttribute>>()

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Attribute.toMinecraft(): Holder<McAttribute> =
    attributes.computeIfAbsent(this) { BuiltInRegistries.ATTRIBUTE.get(Identifier.parse(it.id)).orElseThrow() }

private val effects = ConcurrentHashMap<MobEffect, Holder<McMobEffect>>()

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun MobEffect.toMinecraft(): Holder<McMobEffect> =
    effects.computeIfAbsent(this) { BuiltInRegistries.MOB_EFFECT.get(Identifier.parse(it.id)).orElseThrow() }
