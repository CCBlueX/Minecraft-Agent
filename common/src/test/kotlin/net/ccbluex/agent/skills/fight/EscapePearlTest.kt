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

import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.Random

/**
 * When a low fighter pearls away from its target to eat.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class EscapePearlTest {

    init {
        TestInventories.bootstrap()
    }

    @Test
    fun `low with a pearl and an apple and the target close it escapes`() {
        assertTrue(EscapePearl.wants(0.2, 3.0, hasPearl = true, hasApple = true))
    }

    @Test
    fun `it stays without an apple to eat, at good health or with the target far`() {
        assertFalse(EscapePearl.wants(0.2, 3.0, hasPearl = true, hasApple = false))
        assertFalse(EscapePearl.wants(0.2, 3.0, hasPearl = false, hasApple = true))
        assertFalse(EscapePearl.wants(0.6, 3.0, hasPearl = true, hasApple = true))
        assertFalse(EscapePearl.wants(0.2, 12.0, hasPearl = true, hasApple = true))
    }

    @Test
    fun `escape pearl refuses to throw when health plus absorption is five or less`() {
        val level = TestLevel(TestWorld.flat())
        val self = level.player(TestWorld.feet(0, 1, 0))
        val foe = level.player(TestWorld.feet(3, 1, 0))
        self.inventory.setItem(0, ItemStack(Items.ENDER_PEARL, 2))
        self.inventory.setItem(1, ItemStack(Items.GOLDEN_APPLE, 2))
        self.health = 5f
        val body = Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getPlayer" -> self.toAgent()
                "getLevel" -> level.toAgent()
                "getPlayers" -> listOf<Player>(self.toAgent(), foe.toAgent())
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as AgentBody
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        fight.engage(foe.toAgent())
        assertFalse(EscapePearl().can(fight))
    }
}
