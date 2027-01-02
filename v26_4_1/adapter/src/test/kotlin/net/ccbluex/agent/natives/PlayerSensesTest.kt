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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.blockRegistry
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.resources.ResourceKey
import net.minecraft.world.attribute.EnvironmentAttributeMap
import net.minecraft.world.attribute.EnvironmentAttributeSystem
import net.minecraft.world.attribute.EnvironmentAttributes
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.sheep.Sheep
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.Enchantments
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.test.assertContains
import kotlin.test.assertEquals

/**
 * What the library sees of the game's players, items and entities.
 *
 * @agent claude-opus-5-6
 */
class PlayerSensesTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val registry by lazy { blockRegistry() }
    }

    private val level = TestLevel(TestWorld.flat(), isClientSide = true)
    private val player = level.player(Vec3(0.5, 1.0, 0.5))

    @BeforeEach
    fun load() = assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")

    private fun senses(vararg near: Entity): List<String> {
        val senses = PlayerSenses(registry)
        senses.show(player.toAgent(), near.map { it.toAgent() })
        return senses.toString().lines()
    }

    private fun enchanted(stack: ItemStack, kind: ResourceKey<Enchantment>, enchantmentLevel: Int) = stack.apply {
        enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(kind), enchantmentLevel)
    }

    @Test
    fun `its own state`() {
        player.health = 7f
        player.absorptionAmount = 0f
        player.foodData.foodLevel = 13
        player.addEffect(MobEffectInstance(MobEffects.STRENGTH, 200, 1))
        player.addEffect(MobEffectInstance(MobEffects.LUCK, 200))
        val vitals = senses().first()
        assertContains(vitals, "health: 7.0, max_health: 20.0, absorption: 0.0, food_level: 13")
        assertContains(vitals, "effects: [Effect { kind: Strength, amplifier: 1, duration: 200 }]")
        assertContains(vitals, "last_hurt_by: None")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `where it is`() {
        level.attributes = EnvironmentAttributeSystem.builder().addConstantLayer(
            EnvironmentAttributeMap.builder().set(EnvironmentAttributes.WATER_EVAPORATES, true).build(),
        ).build()
        val environment = senses()[1]
        assertContains(environment, "is_dark_outside: false, can_sleep: true")
        assertContains(environment, "respawn_anchor_works: false, water_evaporates: true")
    }

    @Test
    fun `its inventory`() {
        val sword = enchanted(ItemStack(Items.DIAMOND_SWORD), Enchantments.SHARPNESS, 5)
        sword.damageValue = 20
        val potion = ItemStack(Items.SPLASH_POTION)
        potion.set(DataComponents.POTION_CONTENTS, PotionContents(Potions.STRONG_HEALING))
        player.inventory.setItem(3, enchanted(sword, Enchantments.FIRE_ASPECT, 2))
        player.inventory.setItem(20, potion)
        player.inventory.setItem(30, ItemStack(Items.ENDER_PEARL, 12))
        player.setItemSlot(EquipmentSlot.FEET, ItemStack(Items.IRON_BOOTS))
        player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.SHIELD))
        player.inventory.selectedSlot = 3
        val lines = senses().drop(2).filter { it.isNotEmpty() }
        assertEquals("holds 3", lines.first())
        assertEquals(
            listOf("3: diamond_sword", "20: splash_potion", "30: ender_pearl", "36: iron_boots", "40: shield"),
            lines.drop(1).map { it.substringBefore(" ItemStack") },
        )
        assertContains(lines[1], "count: 1, damage: 20, enchantments: Some([(FireAspect, 2)]), effects: None")
        assertContains(lines[1], "attack_damage: 10.0, attack_speed: 1.5999999")
        assertContains(lines[2], "effects: Some([Effect { kind: InstantHealth, amplifier: 1, duration: 1 }])")
        assertContains(lines[3], "count: 12, damage: 0, enchantments: None, effects: None")
    }

    @Test
    fun `another player`() {
        val other = level.player(Vec3(3.5, 1.0, 0.5), 90f)
        other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SPEAR))
        other.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.SHIELD))
        other.entityData.set(USE_FLAGS, 3)
        other.isShiftKeyDown = true
        other.pose = Pose.CROUCHING
        other.isSprinting = true
        other.hurtTime = 6
        val seen = senses(other).last { it.isNotEmpty() }
        assertContains(seen, "player Entity { id: 2")
        assertContains(seen, "pos: DVec3(3.5, 1.0, 0.5)")
        assertContains(seen, "rotation: Rotation { y_rot: 90.0, x_rot: 0.0 }, on_ground: true, owner: None")
        assertContains(seen, "eye_height: 1.27")
        assertContains(seen, "hurt_time: 6, used_hand: Some(Off), is_blocking: false")
        assertContains(seen, "is_sneaking: true, is_sprinting: true")
        assertContains(seen, "attack_reach: AttackReach { min: 1.875, max: 4.625, margin: 0.0 }")
    }

    @Test
    fun `mobs, arrows and items on the ground`() {
        val creeper = creeper(swell = 9)
        val sheep = Sheep(EntityTypes.SHEEP, level).also {
            it.color = DyeColor.LIME
            it.isBaby = true
        }
        val arrow = Arrow(EntityTypes.ARROW, level).also { it.owner = player }
        val item = ItemEntity(level, 2.0, 1.0, 2.0, ItemStack(Items.GOLDEN_APPLE, 3))
        val near = listOf(creeper, sheep, arrow, item).onEach(level::add)
        val (creeperSeen, sheepSeen, arrowSeen, itemSeen) = senses(*near.toTypedArray()).filter { it.isNotEmpty() }
            .takeLast(near.size)
        assertContains(creeperSeen, "creeper Entity { id: 2")
        assertContains(creeperSeen, "swell: 9, is_enemy: true")
        assertContains(sheepSeen, "is_enemy: false, is_baby: true, is_sheared: false, wool_color: Some(5)")
        assertContains(arrowSeen, "owner: Some(1)")
        assertContains(arrowSeen, "living: None")
        assertContains(itemSeen, "item: Some(ItemStack")
        assertContains(itemSeen, "count: 3")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `an axe on the ground is as fast as its own hand makes it`() {
        val other = level.player(Vec3(3.5, 1.0, 0.5), 90f)
        checkNotNull(other.getAttribute(Attributes.ATTACK_SPEED)).baseValue = 8.0
        other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.DIAMOND_AXE))
        val item = ItemEntity(level, 2.0, 1.0, 2.0, ItemStack(Items.DIAMOND_AXE).also { it.damageValue = 1 })
        val (rival, drop) = senses(other, item.also(level::add)).filter { it.isNotEmpty() }.takeLast(2)
        assertContains(rival, "attack_speed: 5.0")
        assertContains(drop, "damage: 1, enchantments: None, effects: None, components: None")
        other.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY)
        assertContains(senses(other).last { it.isNotEmpty() }, "attack_speed: 8.0")
    }

    @Test
    fun `nothing of the last time stays`() {
        val senses = PlayerSenses(registry)
        player.inventory.setItem(0, enchanted(ItemStack(Items.BOW), Enchantments.INFINITY, 1))
        senses.show(player.toAgent(), listOf(creeper(swell = 1).also(level::add).toAgent()))
        player.inventory.setItem(0, ItemStack.EMPTY)
        senses.show(player.toAgent(), emptyList())
        assertEquals(senses().joinToString("\n"), senses.toString())
    }

    @Test
    fun `more entities than there was room for`() {
        val crowd = List(100) { creeper(swell = it % 28) }.onEach(level::add)
        val seen = senses(*crowd.toTypedArray()).filter { it.startsWith("creeper") }
        assertEquals(crowd.map { it.id }, seen.map { it.substringAfter("id: ").substringBefore(",").toInt() })
        assertEquals(List(100) { it % 28 }, seen.map { it.substringAfter("swell: ").substringBefore(",").toInt() })
    }

    private fun creeper(swell: Int) = Creeper(EntityTypes.CREEPER, level).also {
        SWELL.setInt(it, swell)
    }
}

@Suppress("UNCHECKED_CAST")
internal val USE_FLAGS = LivingEntity::class.java.getDeclaredField("DATA_LIVING_ENTITY_FLAGS")
    .apply { isAccessible = true }.get(null) as EntityDataAccessor<Byte>
private val SWELL = Creeper::class.java.getDeclaredField("swell").apply { isAccessible = true }
