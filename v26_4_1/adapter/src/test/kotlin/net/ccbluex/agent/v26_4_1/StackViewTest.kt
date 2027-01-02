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

import com.mojang.serialization.Lifecycle
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.advancements.predicates.DamageSourcePredicate
import net.minecraft.advancements.predicates.TagPredicate
import net.minecraft.core.HolderSet
import net.minecraft.core.MappedRegistry
import net.minecraft.core.RegistrationInfo
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.food.FoodProperties
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.BlocksAttacks
import net.minecraft.world.item.component.ChargedProjectiles
import net.minecraft.world.item.component.Consumable
import net.minecraft.world.item.component.ItemAttributeModifiers
import net.minecraft.world.item.component.Weapon
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.item.enchantment.LevelBasedValue
import net.minecraft.world.item.enchantment.effects.AddValue
import net.minecraft.world.level.storage.loot.predicates.DamageSourceCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.Enchantment as AgentEnchantment
import net.ccbluex.agent.world.item.Enchantments as AgentEnchantments

/**
 * A stack answers with its own components, not with those of its item.
 *
 * @agent claude-opus-5-6
 */
class StackViewTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val registries = TestLevel(TestWorld.flat()).registryAccess()

    private fun <T : Any> ItemStack.with(type: DataComponentType<T>, value: T?) = apply { set(type, value) }.toAgent()

    private fun enchanted(item: Item, kind: ResourceKey<Enchantment>, level: Int) = ItemStack(item).apply {
        enchant(registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(kind), level)
    }.toAgent()

    @Test
    fun `vanilla items`() {
        val sword = ItemStack(Items.DIAMOND_SWORD).toAgent()
        assertEquals(7f, sword.attackDamage)
        assertEquals(0, sword.disableBlockingTicks)
        assertEquals(0f, ItemStack(Items.BREAD).toAgent().attackDamage)
        assertEquals(32, ItemStack(Items.BREAD).toAgent().consumeTicks)
        assertEquals(16, ItemStack(Items.DRIED_KELP).toAgent().consumeTicks)
        assertEquals(40, ItemStack(Items.HONEY_BOTTLE).toAgent().consumeTicks)
        assertEquals(listOf(0, 0), listOf(Items.STONE, Items.BOW).map { ItemStack(it).toAgent().consumeTicks })
        assertEquals(25, ItemStack(Items.CROSSBOW).toAgent().chargeTicks)
        assertEquals(100, ItemStack(Items.IRON_AXE).toAgent().disableBlockingTicks)
        assertTrue(ItemStack(Items.SHIELD).toAgent().blocksAttacks)
        assertTrue(ItemStack(Items.TOTEM_OF_UNDYING).toAgent().protectsFromDeath)
        assertTrue(ItemStack(Items.TRIDENT).toAgent().canThrow)
        val spear = ItemStack(Items.IRON_SPEAR).toAgent()
        assertTrue(spear.isPiercing && spear.isKinetic)
        assertFalse(ItemStack(Items.IRON_SWORD).toAgent().let { it.isPiercing || it.isKinetic })
        assertEquals(1f, spear.minimumAttackCharge)
        assertEquals(1f, ItemStack(Items.WOODEN_SPEAR).toAgent().attackDamage)
        val harmful = listOf(
            Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.CHORUS_FRUIT,
            Items.CHICKEN,
        )
        assertTrue(harmful.all { ItemStack(it).toAgent().isHarmful })
        val harmless = listOf(Items.BREAD, Items.GOLDEN_APPLE, Items.HONEY_BOTTLE)
        assertFalse(harmless.any { ItemStack(it).toAgent().isHarmful })
    }

    @Test
    fun `components of the stack`() {
        val sword = ItemStack(Items.DIAMOND_SWORD)
        assertFalse(sword.toAgent().canDestroyInCreative)
        val axe = ItemStack(Items.IRON_AXE).get(DataComponents.TOOL)
        assertTrue(sword.with(DataComponents.TOOL, axe).canDestroyInCreative)
        assertTrue(ItemStack(Items.STONE).toAgent().canDestroyInCreative)
        assertEquals(60, sword.with(DataComponents.WEAPON, Weapon(1, 3f)).disableBlockingTicks)
        assertEquals(0.5f, sword.with(DataComponents.MINIMUM_ATTACK_CHARGE, 0.5f).minimumAttackCharge)
        val blocking = ItemStack(Items.SHIELD).get(DataComponents.BLOCKS_ATTACKS)
        val parrying = sword.with(DataComponents.BLOCKS_ATTACKS, blocking)
        assertTrue(parrying.blocksAttacks)
        assertEquals(0, parrying.consumeTicks)
        assertFalse(ItemStack(Items.SHIELD).with(DataComponents.BLOCKS_ATTACKS, null).blocksAttacks)
        assertFalse(ItemStack(Items.TOTEM_OF_UNDYING).with(DataComponents.DEATH_PROTECTION, null).protectsFromDeath)
        val slow = Consumable.builder().consumeSeconds(5f).build()
        val stick = ItemStack(Items.STICK).apply { set(DataComponents.FOOD, FoodProperties(7, 1f, true)) }
        assertNull(stick.toAgent().food)
        val meal = stick.with(DataComponents.CONSUMABLE, slow)
        assertEquals(100, meal.consumeTicks)
        assertEquals(7, meal.food?.nutrition)
        assertFalse(ItemStack(Items.ROTTEN_FLESH).with(DataComponents.CONSUMABLE, slow).isHarmful)
        val loaded = ChargedProjectiles.ofNonEmpty(listOf(ItemStack(Items.FIREWORK_ROCKET)))
        val crossbow = ItemStack(Items.CROSSBOW).with(DataComponents.CHARGED_PROJECTILES, loaded)
        assertEquals(listOf(Items.FIREWORK_ROCKET.toAgent()), crossbow.chargedProjectiles.map { it.item })
    }

    @Test
    fun `attribute modifiers`() {
        val entries = listOf(
            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL to 1.0,
            AttributeModifier.Operation.ADD_MULTIPLIED_BASE to 0.5,
            AttributeModifier.Operation.ADD_VALUE to 3.0,
        )
        val modifiers = entries.fold(ItemAttributeModifiers.builder()) { builder, (operation, amount) ->
            val modifier = AttributeModifier(Identifier.parse("test:${operation.serializedName}"), amount, operation)
            builder.add(Attributes.ATTACK_DAMAGE, modifier, EquipmentSlotGroup.MAINHAND)
        }
        val stick = ItemStack(Items.STICK)
        assertEquals(12f, stick.with(DataComponents.ATTRIBUTE_MODIFIERS, modifiers.build()).attackDamage)
        val endless = AttributeModifier(Identifier.parse("test:endless"), 1e9, AttributeModifier.Operation.ADD_VALUE)
        modifiers.add(Attributes.ATTACK_DAMAGE, endless, EquipmentSlotGroup.MAINHAND)
        assertEquals(2048f, stick.with(DataComponents.ATTRIBUTE_MODIFIERS, modifiers.build()).attackDamage)
    }

    @Test
    fun enchantments() {
        assertEquals(10f, enchanted(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5).attackDamage)
        assertEquals(7f, enchanted(Items.DIAMOND_SWORD, Enchantments.SMITE, 5).attackDamage)
        assertEquals(10, enchanted(Items.CROSSBOW, Enchantments.QUICK_CHARGE, 3).chargeTicks)
        assertFalse(enchanted(Items.TRIDENT, Enchantments.RIPTIDE, 1).canThrow)
        assertTrue(enchanted(Items.TRIDENT, Enchantments.LOYALTY, 3).canThrow)
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun ownEnchantment(level: Int, effect: Enchantment.Builder.() -> Unit) = ItemStack(Items.STICK).apply {
        val cost = Enchantment.constantCost(1)
        val definition = Enchantment.definition(HolderSet.empty(), 1, 10, cost, cost, 1, EquipmentSlotGroup.ANY)
        val id = Identifier.parse("test:own")
        val enchantment = Enchantment.enchantment(definition).apply(effect).build(id)
        val registry = MappedRegistry(Registries.ENCHANTMENT, Lifecycle.stable())
        val key = ResourceKey.create(Registries.ENCHANTMENT, id)
        val holder = registry.register(key, enchantment, RegistrationInfo.BUILT_IN)
        registry.freeze()
        enchant(holder, level)
    }.toAgent()

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `an enchantment counts as what it does`() {
        val once = AddValue(LevelBasedValue.constant(1f))
        val returning = ownEnchantment(2) {
            withEffect(EnchantmentEffectComponents.TRIDENT_RETURN_ACCELERATION, once)
        }
        assertEquals(2, returning.getEnchantmentLevel(AgentEnchantment.of("loyalty")))
        val smashing = ownEnchantment(4) {
            withEffect(EnchantmentEffectComponents.SMASH_DAMAGE_PER_FALLEN_BLOCK, once)
        }
        assertEquals(4, smashing.getEnchantmentLevel(AgentEnchantments.DENSITY))
        val piercing = ownEnchantment(3) {
            withEffect(EnchantmentEffectComponents.ARMOR_EFFECTIVENESS, AddValue(LevelBasedValue.constant(-0.1f)))
        }
        assertEquals(3, piercing.getEnchantmentLevel(AgentEnchantments.BREACH))
        val twice = AddValue(LevelBasedValue.perLevel(2f))
        val guarding = ownEnchantment(3) { withEffect(EnchantmentEffectComponents.DAMAGE_PROTECTION, twice) }
        assertEquals(6, guarding.getEnchantmentLevel(AgentEnchantments.PROTECTION))
        val damageTypes = registries.lookupOrThrow(Registries.DAMAGE_TYPE)
        val fire = DamageSourcePredicate.Builder.damageType()
            .tag(TagPredicate.`is`(damageTypes, DamageTypeTags.IS_FIRE))
        val fireproof = ownEnchantment(3) {
            withEffect(
                EnchantmentEffectComponents.DAMAGE_PROTECTION, twice, DamageSourceCondition.hasDamageSource(fire),
            )
        }
        assertEquals(0, fireproof.getEnchantmentLevel(AgentEnchantments.PROTECTION))
        assertEquals(3, fireproof.getEnchantmentLevel(AgentEnchantment.of("test:own")))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `vanilla enchantments count as themselves`() {
        val protection = enchanted(Items.IRON_HELMET, Enchantments.PROTECTION, 4)
        assertEquals(4, protection.getEnchantmentLevel(AgentEnchantments.PROTECTION))
        val fireproof = enchanted(Items.IRON_HELMET, Enchantments.FIRE_PROTECTION, 4)
        assertEquals(0, fireproof.getEnchantmentLevel(AgentEnchantments.PROTECTION))
        assertEquals(5, enchanted(Items.MACE, Enchantments.DENSITY, 5).getEnchantmentLevel(AgentEnchantments.DENSITY))
        assertEquals(2, enchanted(Items.MACE, Enchantments.BREACH, 2).getEnchantmentLevel(AgentEnchantments.BREACH))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a shield of its own is disabled for its own time`() {
        val blocking = checkNotNull(ItemStack(Items.SHIELD).get(DataComponents.BLOCKS_ATTACKS))
        fun scale(scale: Float) = ItemStack(Items.SHIELD).with(
            DataComponents.BLOCKS_ATTACKS,
            BlocksAttacks(
                blocking.blockDelaySeconds, scale, blocking.damageReductions, blocking.itemDamage,
                blocking.bypassedBy, blocking.blockSound, blocking.disableSound,
            ),
        ).disableCooldownScale
        assertEquals(listOf(1f, 0.5f, 0f), listOf(scale(1f), scale(0.5f), scale(0f)))
        assertEquals(0f, ItemStack(Items.DIAMOND_SWORD).toAgent().disableCooldownScale)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `what heals is told by its effects`() {
        val apples = listOf(Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE)
        assertTrue(apples.all { ItemStack(it).toAgent().isHealing })
        val meals = listOf(Items.BREAD, Items.GOLDEN_CARROT, Items.ROTTEN_FLESH)
        assertFalse(meals.any { ItemStack(it).toAgent().isHealing })
        val healing = ApplyStatusEffectsConsumeEffect(MobEffectInstance(MobEffects.REGENERATION, 200, 1))
        val head = ItemStack(Items.PLAYER_HEAD)
            .with(DataComponents.CONSUMABLE, Consumable.builder().onConsume(healing).build())
        assertTrue(head.isHealing)
        val breads = listOf(true, false).map { always ->
            ItemStack(Items.BREAD).apply { set(DataComponents.FOOD, FoodProperties(4, 1f, always)) }
                .with(DataComponents.CONSUMABLE, Consumable.builder().onConsume(healing).build()).isHealing
        }
        assertEquals(listOf(true, false), breads, "what only the hungry eat heals nobody in a fight")
        val plain = ItemStack(Items.GOLDEN_APPLE).with(DataComponents.CONSUMABLE, Consumable.builder().build())
        assertFalse(plain.isHealing)
    }
}
