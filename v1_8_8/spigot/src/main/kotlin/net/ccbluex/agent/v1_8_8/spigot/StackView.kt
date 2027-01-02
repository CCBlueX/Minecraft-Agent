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
import net.ccbluex.agent.world.item.FoodProperties
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.UseEffects
import net.minecraft.server.v1_8_R3.EnchantmentManager
import net.minecraft.server.v1_8_R3.ItemArmor
import net.minecraft.server.v1_8_R3.ItemFood
import net.minecraft.server.v1_8_R3.ItemGoldenApple
import net.minecraft.server.v1_8_R3.ItemPotion
import net.minecraft.server.v1_8_R3.MobEffectList
import net.minecraft.server.v1_8_R3.PotionBrewer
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
        val game = GameTypes.enchantments[enchantment] ?: return 0
        return EnchantmentManager.getEnchantmentLevel(game.id, handle)
    }

    override val enchantments: Map<Enchantment, Int>
        get() = GameTypes.enchantments.mapValues { (_, game) ->
            EnchantmentManager.getEnchantmentLevel(game.id, handle)
        }.filterValues { it > 0 }

    /**
     * @agent gemini-4-neon
     */
    override val storedEnchantments: Map<Enchantment, Int>
        get() {
            val tag = handle.tag ?: return emptyMap()
            if (!tag.hasKeyOfType("StoredEnchantments", NBT_LIST)) return emptyMap()
            val list = tag.getList("StoredEnchantments", NBT_COMPOUND)
            val result = LinkedHashMap<Enchantment, Int>(list.size())
            for (i in 0 until list.size()) {
                val entry = list.get(i)
                val id = entry.getShort("id").toInt()
                val level = entry.getShort("lvl").toInt()
                val enchantment = GameTypes.enchantments.entries.firstOrNull { it.value.id == id }?.key
                if (enchantment != null && level > 0) result[enchantment] = level
            }
            return result
        }

    override val isEnchantable: Boolean get() = handle.v()

    /**
     * @agent claude-opus-5-6
     */
    override fun isValidRepairItem(repairItem: ItemStack): Boolean =
        (repairItem as? StackView)?.let { handle.item.a(handle, it.handle) } == true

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

    /** @agent gemini-4-neon */
    override val potionId: String?
        get() {
            val potion = handle.item as? ItemPotion ?: return null
            if (handle.data == 0) return "minecraft:water"
            if (!potion.h(handle).isNullOrEmpty()) return null
            return when (PotionBrewer.c(handle.data)) {
                "potion.prefix.awkward" -> "minecraft:awkward"
                "potion.prefix.thick" -> "minecraft:thick"
                else -> "minecraft:mundane"
            }
        }

    /**
     * As the brewing stand of 1.8 decides it: the potion has to splash or to get other effects.
     *
     * @agent claude-opus-5-6
     */
    override fun brewedWith(reagent: Item): ItemStack {
        val potion = handle.item as? ItemPotion ?: return EMPTY
        val added = (reagent.getDefaultInstance() as? StackView)?.handle ?: return EMPTY
        if (!added.item.l(added)) return EMPTY
        val data = PotionBrewer.a(handle.data, added.item.j(added))
        val before = potion.e(handle.data)
        val after = potion.e(data)
        val isSplashed = ItemPotion.f(data) && !ItemPotion.f(handle.data)
        val isSame = data == handle.data || handle.data > 0 && before === after ||
            before != null && (before == after || after == null)
        return if (isSplashed || !isSame) StackView(handle.cloneItemStack().apply { setData(data) }) else EMPTY
    }

    /**
     * @agent gemini-4-neon
     */
    override fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double = when (attribute) {
        Attributes.ATTACK_DAMAGE -> {
            if (slot != EquipmentSlot.MAINHAND) {
                base
            } else {
                base + handle.B().get(ATTACK_DAMAGE).filter { it.c() == 0 }.sumOf { it.d() }
            }
        }
        ARMOR_ATTRIBUTE -> {
            val armor = handle.item as? ItemArmor
            if (armor == null || slot != equipmentSlot) base else base + armor.c
        }
        else -> base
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

    override val fireworkFlightDuration: Int? get() = null

    override fun canGlideUsing(slot: EquipmentSlot): Boolean = false

    override val hoverName: String
        get() {
            val tag = handle.tag
            if (tag != null && tag.hasKeyOfType("display", NBT_COMPOUND)) {
                val display = tag.getCompound("display")
                if (display.hasKeyOfType("Name", NBT_STRING)) return display.getString("Name")
            }
            return handle.name ?: item.id
        }

    override val lore: List<String>
        get() {
            val tag = handle.tag ?: return emptyList()
            if (!tag.hasKeyOfType("display", NBT_COMPOUND)) return emptyList()
            val display = tag.getCompound("display")
            if (!display.hasKeyOfType("Lore", NBT_LIST)) return emptyList()
            val list = display.getList("Lore", NBT_STRING)
            return List(list.size()) { list.getString(it) }
        }

    override val containerItems: List<ItemStack>
        get() {
            val tag = handle.tag ?: return emptyList()
            if (!tag.hasKeyOfType("BlockEntityTag", NBT_COMPOUND)) return emptyList()
            val blockTag = tag.getCompound("BlockEntityTag")
            if (!blockTag.hasKeyOfType("Items", NBT_LIST)) return emptyList()
            val list = blockTag.getList("Items", NBT_COMPOUND)
            return buildList(list.size()) {
                for (i in 0 until list.size()) {
                    val stack = of(McItemStack.createStack(list.get(i)))
                    if (!stack.isEmpty) add(stack)
                }
            }
        }

    override fun sameData(other: ItemStack): Boolean {
        val game = (other as? StackView)?.handle ?: return false
        return handle.data == game.data && handle.tag == game.tag
    }

    override fun equals(other: Any?): Boolean = other is StackView && other.handle === handle

    override fun hashCode(): Int = System.identityHashCode(handle)

    companion object {
        private const val NBT_STRING = 8
        private const val NBT_LIST = 9
        private const val NBT_COMPOUND = 10
        private const val ATTACK_DAMAGE = "generic.attackDamage"
        private val ARMOR_ATTRIBUTE = Attribute.of("armor")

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
