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

package net.ccbluex.agent.skills.gear

import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.TestInventories.stack
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemAttributeModifiers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot

/**
 * Gear scores by the values of the stacks, combined and scaled by health.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class GearScoreTest {

    private val inventory = TestInventories.of()

    @Test
    fun weaponsScoreByDamageAndPace() {
        assertEquals(4.0, GearScore.weaponScore(stack(Items.WOODEN_SWORD)), 1e-5)
        assertEquals(5.0, GearScore.weaponScore(stack(Items.STONE_SWORD)), 1e-5)
        assertEquals(6.0, GearScore.weaponScore(stack(Items.IRON_SWORD)), 1e-5)
        assertEquals(8.0, GearScore.weaponScore(stack(Items.NETHERITE_SWORD)), 1e-5)
        assertEquals(5.625, GearScore.weaponScore(stack(Items.DIAMOND_AXE)), 1e-5)
        assertEquals(6.0, GearScore.weaponScore(stack(Items.MACE)), 1e-5)
        assertEquals(0.0, GearScore.weaponScore(stack(Items.DIAMOND_PICKAXE)), 1e-5)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun aStackScoresByItsOwnValues() {
        val sword = stack(Items.WOODEN_SWORD, Attributes.ATTACK_DAMAGE, 11.0, EquipmentSlotGroup.MAINHAND)
        assertEquals(12.0, GearScore.weaponScore(sword), 1e-5)
        val helmet = stack(Items.LEATHER_HELMET, Attributes.ARMOR, 9.0, EquipmentSlotGroup.HEAD)
        assertEquals(9.0, GearScore.armorScore(helmet))
        assertTrue(GearScore.armorScore(helmet) > GearScore.armorScore(stack(Items.NETHERITE_HELMET)))
        val useless = stack(Items.DIAMOND_HELMET, Attributes.LUCK, 1.0, EquipmentSlotGroup.HEAD)
        assertNull(GearScore.armorSlot(useless))
        inventory.setItem(0, stack(Items.NETHERITE_SWORD))
        inventory.setItem(GearScore.wornIndex(EquipmentSlot.HEAD), stack(Items.DIAMOND_HELMET))
        assertTrue(GearScore.isUpgrade(inventory, sword))
        assertTrue(GearScore.isUpgrade(inventory, helmet))
    }

    private fun stack(item: Item, attribute: Holder<Attribute>, amount: Double, slots: EquipmentSlotGroup) =
        ItemStack(item).apply {
            val modifier = AttributeModifier(Identifier.withDefaultNamespace("test"), amount, Operation.ADD_VALUE)
            val modifiers = ItemAttributeModifiers.EMPTY.withModifierAdded(attribute, modifier, slots)
            set(DataComponents.ATTRIBUTE_MODIFIERS, modifiers)
        }.toAgent()

    @Test
    fun armorScoresBySlotAndTier() {
        assertEquals(1.0, GearScore.armorScore(stack(Items.LEATHER_HELMET)))
        assertEquals(3.0, GearScore.armorScore(stack(Items.LEATHER_CHESTPLATE)))
        assertEquals(2.0, GearScore.armorScore(stack(Items.CHAINMAIL_HELMET)))
        assertEquals(6.0, GearScore.armorScore(stack(Items.IRON_CHESTPLATE)))
        assertEquals(6.4, GearScore.armorScore(stack(Items.DIAMOND_LEGGINGS)))
        assertEquals(3.6, GearScore.armorScore(stack(Items.NETHERITE_BOOTS)))
        assertEquals(EquipmentSlot.FEET, GearScore.armorSlot(stack(Items.IRON_BOOTS)))
        assertNull(GearScore.armorSlot(stack(Items.ELYTRA)))
        assertNull(GearScore.armorSlot(stack(Items.CARVED_PUMPKIN)))
    }

    @Test
    fun fullIronIsGood() {
        val armor = listOf(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)
            .sumOf { GearScore.armorScore(stack(it)) }
        val gear = GearScore(armor, GearScore.weaponScore(stack(Items.IRON_SWORD)), 1.0)
        assertEquals(GearScore.GOOD, gear.equipment, 1e-5)
        assertEquals(0.0, gear.weakness, 1e-5)
        assertEquals(1.0, GearScore(0.0, 0.0, 1.0).weakness)
    }

    @Test
    fun missingHealthHalvesTheScoreAtMost() {
        assertEquals(12.0, GearScore(12.0, 0.0, 1.0).score)
        assertEquals(6.0, GearScore(12.0, 0.0, 0.0).score)
        assertEquals(9.0, GearScore(12.0, 0.0, 0.5).score)
    }

    @Test
    fun upgradesBeatWornAndCarriedGear() {
        inventory.setItem(0, stack(Items.STONE_SWORD))
        inventory.setItem(1, stack(Items.IRON_CHESTPLATE))
        inventory.setItem(GearScore.wornIndex(EquipmentSlot.HEAD), stack(Items.DIAMOND_HELMET))

        assertTrue(GearScore.isUpgrade(inventory, stack(Items.IRON_SWORD)))
        assertFalse(GearScore.isUpgrade(inventory, stack(Items.WOODEN_SWORD)))
        assertFalse(GearScore.isUpgrade(inventory, stack(Items.CHAINMAIL_CHESTPLATE)))
        assertTrue(GearScore.isUpgrade(inventory, stack(Items.DIAMOND_CHESTPLATE)))
        assertFalse(GearScore.isUpgrade(inventory, stack(Items.IRON_HELMET)))
        assertTrue(GearScore.isUpgrade(inventory, stack(Items.LEATHER_BOOTS)))
    }

    @Test
    fun `chainmail scores below iron and mace spear and trident have nonzero weapon scores`() {
        val chainChest = GearScore.armorScore(stack(Items.CHAINMAIL_CHESTPLATE))
        assertTrue(chainChest < GearScore.armorScore(stack(Items.IRON_CHESTPLATE)))
        val chainLegs = GearScore.armorScore(stack(Items.CHAINMAIL_LEGGINGS))
        assertTrue(chainLegs < GearScore.armorScore(stack(Items.IRON_LEGGINGS)))
        assertTrue(GearScore.armorScore(stack(Items.CHAINMAIL_BOOTS)) < GearScore.armorScore(stack(Items.IRON_BOOTS)))
        val goldChest = GearScore.armorScore(stack(Items.GOLDEN_CHESTPLATE))
        assertTrue(goldChest > GearScore.armorScore(stack(Items.LEATHER_CHESTPLATE)))
        assertTrue(GearScore.armorScore(stack(Items.TURTLE_HELMET)) >= 2.0)
        assertTrue(GearScore.weaponScore(stack(Items.MACE)) > 0.0)
        assertTrue(GearScore.weaponScore(stack(Items.TRIDENT)) > 0.0)
        assertTrue(GearScore.weaponScore(stack(Items.IRON_SPEAR)) > 0.0)
    }

    @Test
    fun `wardrobe never strips worn elytra for a chestplate`() {
        val level = TestLevel(TestWorld.flat())
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0))
        mcPlayer.setItemSlot(McEquipmentSlot.CHEST, ItemStack(Items.ELYTRA))
        mcPlayer.inventory.setItem(0, ItemStack(Items.DIAMOND_CHESTPLATE))
        var swapped = 0
        val base = TestBody(mcPlayer)
        val body = Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "getLevel" -> level.toAgent()
                method.name == "getPlayer" -> mcPlayer.toAgent()
                method.name == "getPlayers" -> listOf<Player>(mcPlayer.toAgent())
                method.name == "swapWithHotbar" -> {
                    swapped++
                    Unit
                }
                method.declaringClass.isAssignableFrom(TestBody::class.java) ->
                    method.invoke(base, *(args ?: emptyArray()))
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as AgentBody
        val wardrobe = Wardrobe()
        val agent = Agent(body, Navigator(body), Skills(gear = wardrobe))
        wardrobe.tick(agent)
        assertEquals(0, swapped)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun aFasterHandMakesMoreOfAnAxe() {
        val (sword, axe) = listOf(Items.IRON_SWORD, Items.DIAMOND_AXE).map(::stack)
        assertEquals(5.625, GearScore.weaponScore(axe), 1e-5)
        assertEquals(9.0, GearScore.weaponScore(axe, attackSpeed = 8.0), 1e-5)
        inventory.setItem(0, sword)
        assertFalse(GearScore.isUpgrade(inventory, axe))
        assertTrue(GearScore.isUpgrade(inventory, axe, attackSpeed = 8.0))
    }
}
