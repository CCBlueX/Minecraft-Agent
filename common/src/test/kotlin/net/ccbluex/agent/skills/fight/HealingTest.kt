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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.component.DataComponents
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.Consumable
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * How much of its health a fighter has left when it heals.
 *
 * @agent claude-opus-5-6
 */
class HealingTest {

    init {
        TestInventories.bootstrap()
    }

    private fun fight(health: Float, maxHealth: Double, item: Item) = fight(health, maxHealth, ItemStack(item))

    private fun fight(health: Float, maxHealth: Double, stack: ItemStack, distance: Double = 4.0): BuiltInFight {
        val level = TestLevel(TestWorld.flat())
        val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        checkNotNull(player.getAttribute(Attributes.MAX_HEALTH)).baseValue = maxHealth
        player.health = player.maxHealth
        player.inventory.setItem(0, stack)
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 0.5 + distance))
        val body = FakeAgentBody(player)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        fight.engage(rival.toAgent())
        fight.tick(testAgent(body, Skills(fight = fight)))
        player.health = health
        return fight
    }

    @Test
    fun `drinks soup at three fifths of its health`() {
        fun drinks(health: Float, maxHealth: Double) = Soup().can(fight(health, maxHealth, Items.MUSHROOM_STEW))
        assertTrue(drinks(12f, 20.0))
        assertFalse(drinks(12.5f, 20.0))
        assertTrue(drinks(24f, 40.0))
        assertFalse(drinks(24.5f, 40.0))
    }

    @Test
    fun `stops eating a golden apple next to an opponent with seven tenths of its health`() {
        fun eatsOn(health: Float, maxHealth: Double): Boolean {
            val fight = fight(health, maxHealth, Items.GOLDEN_APPLE)
            val apple = Gapple()
            apple.begin(fight)
            (fight.body as FakeAgentBody).isUsingItem = true
            return apple.tick(fight)
        }
        assertTrue(eatsOn(13.5f, 20.0))
        assertFalse(eatsOn(14f, 20.0))
        assertTrue(eatsOn(27.5f, 40.0))
        assertFalse(eatsOn(28f, 40.0))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `eats on next to an opponent when what heals is nearly eaten`() {
        fun eatsOn(health: Float, seconds: Float): Boolean {
            val healing = ApplyStatusEffectsConsumeEffect(MobEffectInstance(MobEffects.REGENERATION, 100))
            val head = ItemStack(Items.PLAYER_HEAD)
            head.set(DataComponents.CONSUMABLE, Consumable.builder().consumeSeconds(seconds).onConsume(healing).build())
            val fight = fight(health, maxHealth = 20.0, head, distance = 2.5)
            val apple = Gapple()
            apple.begin(fight)
            (fight.body as FakeAgentBody).isUsingItem = true
            return apple.tick(fight)
        }
        assertEquals(listOf(true, false), listOf(0.5f, 0.6f).map { eatsOn(health = 8f, seconds = it) })
        assertEquals(listOf(true, false), listOf(0.9f, 1f).map { eatsOn(health = 3f, seconds = it) })
    }
}
