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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.fight.Fight
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemAttributeModifiers
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * When a survival player fights and when it backs away.
 *
 * @agent claude-opus-5-6
 */
class DangersTest {

    init {
        TestInventories.bootstrap()
    }

    private fun fights(
        health: Float,
        maxHealth: Double,
        zombies: Int,
        weapon: ItemStack = ItemStack(Items.IRON_SWORD),
    ): Boolean {
        val level = TestLevel(TestWorld.flat())
        val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        checkNotNull(player.getAttribute(Attributes.MAX_HEALTH)).baseValue = maxHealth
        player.health = health
        player.inventory.setItem(0, weapon)
        repeat(zombies) { index ->
            val zombie = Zombie(level)
            zombie.snapTo(Vec3(0.5 + 2 * index, 1.0, 4.5).toMinecraft(), 0f, 0f)
            level.add(zombie)
        }
        var engaged = false
        val fight = Proxy.newProxyInstance(Fight::class.java.classLoader, arrayOf(Fight::class.java)) { _, method, _ ->
            if (method.name == "engage") engaged = true
            null
        } as Fight
        val dangers = Dangers()
        assertTrue(dangers.tick(testAgent(FakeAgentBody(player), Skills(fight = fight)), sheltered = false))
        assertNotNull(dangers.threat)
        return engaged
    }

    @Test
    fun `backs away from one monster at two fifths of its health`() {
        assertTrue(fights(8.5f, 20.0, zombies = 1))
        assertFalse(fights(8f, 20.0, zombies = 1))
        assertTrue(fights(16.5f, 40.0, zombies = 1))
        assertFalse(fights(16f, 40.0, zombies = 1))
    }

    @Test
    fun `takes on two monsters with four fifths of its health`() {
        assertTrue(fights(16f, 20.0, zombies = 2))
        assertFalse(fights(15.5f, 20.0, zombies = 2))
        assertTrue(fights(32f, 40.0, zombies = 2))
        assertFalse(fights(31.5f, 40.0, zombies = 2))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `fights with what does damage, not with what is called a sword`() {
        val id = Identifier.withDefaultNamespace("test")
        val harder = AttributeModifier(id, 5.0, AttributeModifier.Operation.ADD_VALUE)
        val club = ItemStack(Items.STICK)
        val modifiers = ItemAttributeModifiers.EMPTY
            .withModifierAdded(Attributes.ATTACK_DAMAGE, harder, EquipmentSlotGroup.MAINHAND)
        club.set(DataComponents.ATTRIBUTE_MODIFIERS, modifiers)
        val toy = ItemStack(Items.IRON_SWORD)
        toy.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
        assertTrue(fights(20f, 20.0, zombies = 1, weapon = club))
        assertFalse(fights(20f, 20.0, zombies = 1, weapon = toy))
    }
}
