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

package net.ccbluex.agent.world.item

import net.ccbluex.agent.world.TagKey
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.MobEffectInstance

/**
 * A stack of items with its data. The adapter wraps the game's stacks, so a stack read from an inventory shows later
 * changes to it, as the game's does; [copy] keeps one as it is.
 *
 * @agent claude-opus-5-5
 */
public abstract class ItemStack {

    public abstract val item: Item

    public abstract val count: Int

    public abstract val maxStackSize: Int

    public abstract val damageValue: Int

    public abstract val maxDamage: Int

    public abstract val isDamageableItem: Boolean

    public open val isEmpty: Boolean get() = item === Item.AIR || count <= 0

    public abstract fun copy(): ItemStack

    /**
     * How fast this item mines [state]: 1 by hand, more with the right tool.
     */
    public abstract fun getDestroySpeed(state: BlockState): Float

    /**
     * What held in the main hand it adds to that speed where it is the right tool, as Efficiency does.
     *
     * @agent claude-opus-5-6
     */
    internal val miningEfficiency: Float
        get() = computeAttribute(Attributes.MINING_EFFICIENCY, 0.0, EquipmentSlot.MAINHAND).toFloat()

    /**
     * How fast it mines [state] with [efficiency] added where it is the right tool.
     *
     * @agent claude-opus-5-6
     */
    internal fun miningSpeed(state: BlockState, efficiency: Float = miningEfficiency): Float {
        val speed = getDestroySpeed(state)
        return if (speed > 1f) speed + efficiency else speed
    }

    public abstract fun isCorrectToolForDrops(state: BlockState): Boolean

    /**
     * Whether the item is a tool the game gives mining rules, such as a pickaxe; false where an adapter does not tell.
     */
    public open val isTool: Boolean get() = false

    /**
     * Whether a player in creative mode destroys blocks with it in hand; a sword destroys none.
     *
     * @agent claude-opus-5-6
     */
    public open val canDestroyInCreative: Boolean get() = true

    /**
     * Whether it is a tool made for [state], one the block drops its item for; false where an adapter does not tell.
     */
    public open fun isToolCorrectForDrops(state: BlockState): Boolean = false

    public abstract fun getEnchantmentLevel(enchantment: Enchantment): Int

    public abstract val enchantments: Map<Enchantment, Int>

    /**
     * What eating it gives; null for anything that is no food.
     */
    public abstract val food: FoodProperties?

    /**
     * The effects of a potion, splash or lingering potion or tipped arrow; null for other items.
     */
    public abstract val potionEffects: List<MobEffectInstance>?

    /**
     * [base] with this item's modifiers of [attribute] applied, as when held or worn in [slot].
     */
    public abstract fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double

    /**
     * The slot this item is worn in; null for items that are not worn.
     */
    public abstract val equipmentSlot: EquipmentSlot?

    public abstract val useEffects: UseEffects

    /**
     * How many ticks eating or drinking it takes; 0 for what is not consumed.
     */
    public open val consumeTicks: Int get() = 0

    /**
     * Whether eating it teleports or gives a bad effect.
     */
    public open val isHarmful: Boolean get() = false

    /**
     * Whether eating it heals or protects, hungry or not, as a golden apple does.
     */
    public open val isHealing: Boolean get() = false

    /**
     * The damage of a charged hit with it against anything, its enchantments included; 0 for what hits no harder than
     * a bare hand and [isPiercing] nothing.
     */
    public open val attackDamage: Float get() = 0f

    /**
     * The attack charge below which a hit with it does nothing, 0 to 1.
     */
    public open val minimumAttackCharge: Float get() = 0f

    /**
     * Whether it stabs all it points at instead of hitting one entity, as a spear does.
     */
    public open val isPiercing: Boolean get() = false

    /**
     * Whether held out it hurts by how fast its holder and what it meets close in, as a spear does.
     *
     * @agent claude-opus-5-6
     */
    public open val isKinetic: Boolean get() = false

    /**
     * For how many ticks a hit with it disables the shield of who blocks.
     */
    public open val disableBlockingTicks: Int get() = 0

    /**
     * Whether it blocks attacks while in use, as a shield does.
     */
    public open val blocksAttacks: Boolean get() = false

    /**
     * How much of [disableBlockingTicks] a hit takes from it while it blocks; 0 for what no hit disables.
     */
    public open val disableCooldownScale: Float get() = 0f

    /**
     * Whether it saves who holds it from death, as a totem does.
     */
    public open val protectsFromDeath: Boolean get() = false

    /**
     * How many ticks charging it takes; 0 for anything but a crossbow.
     */
    public open val chargeTicks: Int get() = 0

    /**
     * How many ticks of smelting one of it is good for in a furnace; 0 for what is no fuel.
     */
    public open val burnTicks: Int get() = 0

    /**
     * What a charged crossbow shoots.
     */
    public open val chargedProjectiles: List<ItemStack> get() = emptyList()

    /**
     * Whether it leaves the hand when let go, as a trident does that neither carries its thrower nor is about to break.
     */
    public open val canThrow: Boolean get() = false

    /**
     * The flight duration of a firework rocket; null for other items.
     */
    public abstract val fireworkFlightDuration: Int?

    /**
     * The colour it was dyed in, as leather armour can be; null for all else.
     */
    public open val dyedColor: Int? get() = null

    /**
     * Whether worn in [slot] this item lets its wearer glide, as an elytra that is not about to break.
     */
    public abstract fun canGlideUsing(slot: EquipmentSlot): Boolean

    /**
     * Whether it lets its wearer glide in the slot it is worn in.
     *
     * @agent claude-opus-5-6
     */
    internal val isGlider: Boolean get() = equipmentSlot?.let(::canGlideUsing) == true

    /**
     * Attacks a second with it in the main hand of who attacks [base] times a second with a bare one.
     *
     * @agent claude-opus-5-6
     */
    internal fun attackSpeed(base: Double = Attributes.DEFAULT_ATTACK_SPEED): Double =
        computeAttribute(Attributes.ATTACK_SPEED, base, EquipmentSlot.MAINHAND)

    public fun `is`(item: Item): Boolean = this.item === item

    public fun `is`(tag: TagKey<Item>): Boolean = item.`is`(tag)

    override fun toString(): String = "$count $item"

    public companion object {
        @JvmField
        public val EMPTY: ItemStack = Empty

        /**
         * Whether both are the same item with the same data and count.
         */
        @JvmStatic
        public fun matches(a: ItemStack, b: ItemStack): Boolean =
            a === b || a.isEmpty && b.isEmpty || a.count == b.count && isSameItemSameComponents(a, b)

        @JvmStatic
        public fun isSameItemSameComponents(a: ItemStack, b: ItemStack): Boolean =
            a.item === b.item && a.sameData(b)
    }

    /**
     * Whether [other] carries the same data (damage, enchantments, contents) as this stack.
     */
    protected abstract fun sameData(other: ItemStack): Boolean

    private object Empty : ItemStack() {
        override val item: Item get() = Item.AIR
        override val count: Int get() = 0
        override val maxStackSize: Int get() = 64
        override val damageValue: Int get() = 0
        override val maxDamage: Int get() = 0
        override val isDamageableItem: Boolean get() = false
        override val isEmpty: Boolean get() = true
        override fun copy(): ItemStack = this
        override fun getDestroySpeed(state: BlockState): Float = 1f
        override fun isCorrectToolForDrops(state: BlockState): Boolean = false
        override fun getEnchantmentLevel(enchantment: Enchantment): Int = 0
        override val enchantments: Map<Enchantment, Int> get() = emptyMap()
        override val food: FoodProperties? get() = null
        override val potionEffects: List<MobEffectInstance>? get() = null
        override fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double = base
        override val equipmentSlot: EquipmentSlot? get() = null
        override val useEffects: UseEffects get() = UseEffects.DEFAULT
        override val fireworkFlightDuration: Int? get() = null
        override fun canGlideUsing(slot: EquipmentSlot): Boolean = false
        override fun sameData(other: ItemStack): Boolean = other.isEmpty
    }
}

/**
 * @agent claude-opus-5-5
 */
public class FoodProperties(public val nutrition: Int, public val saturation: Float, public val canAlwaysEat: Boolean)

/**
 * How using an item changes moving: whether the player may sprint and how fast it walks meanwhile.
 *
 * @agent claude-opus-5-5
 */
public class UseEffects(public val canSprint: Boolean, public val speedMultiplier: Float) {
    public companion object {
        @JvmField
        public val DEFAULT: UseEffects = UseEffects(false, 0.2f)
    }
}
