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

import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffectInstance
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.FoodProperties
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.UseEffects
import net.minecraft.server.v1_8_R3.EnchantmentManager
import net.minecraft.server.v1_8_R3.EnumAnimation
import net.minecraft.server.v1_8_R3.EnumMonsterType
import net.minecraft.server.v1_8_R3.ItemArmor
import net.minecraft.server.v1_8_R3.ItemFish
import net.minecraft.server.v1_8_R3.ItemFood
import net.minecraft.server.v1_8_R3.ItemGoldenApple
import net.minecraft.server.v1_8_R3.ItemPotion
import net.minecraft.server.v1_8_R3.ItemSword
import net.minecraft.server.v1_8_R3.Items
import net.minecraft.server.v1_8_R3.MobEffectList
import net.minecraft.server.v1_8_R3.TileEntityFurnace
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack

/**
 * A 1.8 item stack as the library sees it: the modern item it is, its enchantments by modern name, its food and the
 * effects it gives, read from 1.8's item code.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class StackView(val handle: McItemStack) : ItemStack() {

    override val item: Item get() = GameTypes.toAgent(handle.item, handle.data)

    override val count: Int get() = handle.count

    override val maxStackSize: Int get() = handle.maxStackSize

    override val damageValue: Int get() = if (handle.e()) handle.h() else 0

    override val maxDamage: Int get() = handle.j()

    override val isDamageableItem: Boolean get() = handle.e()

    /**
     * @agent gemini-4-neon
     */
    override fun copy(): ItemStack = of(handle.cloneItemStack())

    override fun getDestroySpeed(state: BlockState): Float = handle.a((state as StateView).data.block)

    override fun isCorrectToolForDrops(state: BlockState): Boolean = handle.b((state as StateView).data.block)

    override fun getEnchantmentLevel(enchantment: Enchantment): Int {
        val id = ENCHANTMENTS[enchantment.id] ?: return 0
        return EnchantmentManager.getEnchantmentLevel(id, handle)
    }

    override val enchantments: Map<Enchantment, Int>
        get() = ENCHANTMENTS.mapNotNull { (name, id) ->
            EnchantmentManager.getEnchantmentLevel(id, handle).takeIf { it > 0 }?.let { Enchantment.of(name) to it }
        }.toMap()

    /**
     * @agent gemini-4-neon
     */
    override val food: FoodProperties?
        get() {
            val food = handle.item as? ItemFood ?: return null
            val nutrition = food.getNutrition(handle)
            return FoodProperties(
                nutrition,
                nutrition * food.getSaturationModifier(handle) * 2f,
                food.g() || food is ItemGoldenApple,
            )
        }

    override val potionEffects: List<MobEffectInstance>?
        get() = when (val game = handle.item) {
            is ItemPotion -> game.h(handle).orEmpty().map { effect(it.effectId, it.duration, it.amplifier) }
            is ItemGoldenApple -> if (handle.data > 0) ENCHANTED_GOLDEN_APPLE else GOLDEN_APPLE
            else -> null
        }

    override val isHealing: Boolean get() = handle.item is ItemGoldenApple
    override val canDestroyInCreative: Boolean get() = handle.item !is ItemSword

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double = when (attribute) {
        Attributes.ATTACK_DAMAGE -> if (slot == EquipmentSlot.MAINHAND) hitDamage(base) else base
        Attributes.ARMOR -> {
            val armor = handle.item as? ItemArmor
            if (armor == null || slot != equipmentSlot) base else base + armor.c
        }
        Attributes.MINING_EFFICIENCY -> {
            val level = getEnchantmentLevel(Enchantments.EFFICIENCY)
            if (level == 0 || slot != EquipmentSlot.MAINHAND) base else base + level * level + 1
        }
        else -> base
    }

    /** @agent claude-opus-5-6 */
    private fun hitDamage(base: Double): Double {
        val amounts = handle.B().get(ATTACK_DAMAGE).groupBy({ it.c() }, { it.d() })
        val added = base + amounts[0].orEmpty().sum()
        return amounts[2].orEmpty().fold(added + added * amounts[1].orEmpty().sum()) { damage, by -> damage * (1 + by) }
    }

    override val equipmentSlot: EquipmentSlot?
        get() = when ((handle.item as? ItemArmor)?.b) {
            0 -> EquipmentSlot.HEAD
            1 -> EquipmentSlot.CHEST
            2 -> EquipmentSlot.LEGS
            3 -> EquipmentSlot.FEET
            else -> null
        }

    override val useEffects: UseEffects get() = UseEffects.DEFAULT

    override val consumeTicks: Int
        get() = when (handle.m()) {
            EnumAnimation.EAT, EnumAnimation.DRINK -> if (isSplash) 0 else handle.l()
            else -> 0
        }

    private val isSplash: Boolean get() = handle.item is ItemPotion && ItemPotion.f(handle.data)

    override val isHarmful: Boolean
        get() = handle.item in HARMFUL || handle.item === Items.FISH && handle.data == PUFFERFISH

    override val attackDamage: Float
        get() {
            val damage = computeAttribute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND).toFloat() +
                EnchantmentManager.a(handle, EnumMonsterType.UNDEFINED)
            return if (damage > 1f) damage else 0f
        }

    override val burnTicks: Int get() = TileEntityFurnace.fuelTime(handle)

    override val fireworkFlightDuration: Int? get() = null

    override val dyedColor: Int?
        get() = (handle.item as? ItemArmor)?.takeIf { it.d_(handle) }?.b(handle)

    override fun canGlideUsing(slot: EquipmentSlot): Boolean = false

    override fun sameData(other: ItemStack): Boolean {
        val game = (other as? StackView)?.handle ?: return false
        return handle.data == game.data && handle.tag == game.tag
    }

    companion object {
        private const val ATTACK_DAMAGE = "generic.attackDamage"
        private val PUFFERFISH = ItemFish.EnumFish.PUFFERFISH.a()
        private val HARMFUL =
            setOf(Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.POISONOUS_POTATO, Items.CHICKEN)

        private val ENCHANTMENTS = mapOf(
            "minecraft:protection" to 0, "minecraft:fire_protection" to 1, "minecraft:feather_falling" to 2,
            "minecraft:blast_protection" to 3, "minecraft:projectile_protection" to 4, "minecraft:respiration" to 5,
            "minecraft:aqua_affinity" to 6, "minecraft:thorns" to 7, "minecraft:depth_strider" to 8,
            "minecraft:sharpness" to 16, "minecraft:smite" to 17, "minecraft:bane_of_arthropods" to 18,
            "minecraft:knockback" to 19, "minecraft:fire_aspect" to 20, "minecraft:looting" to 21,
            "minecraft:efficiency" to 32, "minecraft:silk_touch" to 33, "minecraft:unbreaking" to 34,
            "minecraft:fortune" to 35, "minecraft:power" to 48, "minecraft:punch" to 49, "minecraft:flame" to 50,
            "minecraft:infinity" to 51, "minecraft:luck_of_the_sea" to 61, "minecraft:lure" to 62,
        )

        private val EFFECTS = listOf(
            "speed", "slowness", "haste", "mining_fatigue", "strength", "instant_health", "instant_damage",
            "jump_boost", "nausea", "regeneration", "resistance", "fire_resistance", "water_breathing", "invisibility",
            "blindness", "night_vision", "hunger", "weakness", "poison", "wither", "health_boost", "absorption",
            "saturation",
        )

        private val GOLDEN_APPLE = listOf(
            effect(MobEffectList.REGENERATION.id, 100, 1),
            effect(MobEffectList.ABSORBTION.id, 2400, 0),
        )
        private val ENCHANTED_GOLDEN_APPLE = listOf(
            effect(MobEffectList.REGENERATION.id, 600, 4),
            effect(MobEffectList.RESISTANCE.id, 6000, 0),
            effect(MobEffectList.FIRE_RESISTANCE.id, 6000, 0),
            effect(MobEffectList.ABSORBTION.id, 2400, 0),
        )

        fun effectOf(id: Int): MobEffect = MobEffect.of(EFFECTS.getOrElse(id - 1) { "unknown_$id" })

        fun effect(id: Int, duration: Int, amplifier: Int) = MobEffectInstance(effectOf(id), duration, amplifier)

        fun of(stack: McItemStack?): ItemStack =
            if (stack == null || stack.item == null || stack.count <= 0) EMPTY else StackView(stack)
    }
}
