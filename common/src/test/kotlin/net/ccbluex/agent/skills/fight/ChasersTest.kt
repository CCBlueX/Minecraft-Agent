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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class ChasersTest {

    private val ahead = Vec3(0.0, 0.0, 1.0)
    private val back = Vec3(0.0, 0.0, -1.0)

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    /**
     * The [opponents] of a fighter on a floor that reaches [size] blocks to each side, [behind] blocks to its back.
     */
    private fun chasers(
        vararg opponents: Vec3,
        size: Int = 30,
        behind: Int = size,
        weapon: ItemStack = ItemStack.EMPTY,
    ): Chasers {
        val level = TestLevel(TestWorld().fill(-size, 63, -behind, size, 63, size))
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5))
        val others = opponents.mapIndexed { index, at ->
            level.playerNamed("Other$index", at).also { it.setItemInHand(InteractionHand.MAIN_HAND, weapon) }.toAgent()
        }
        val fight = BuiltInFight(FakeAgentBody(me), SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT)
        return Chasers(fight, others)
    }

    @Test
    fun `backing off from two is safer than walking into them`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 4.5), Vec3(1.5, 64.0, 4.5))
        val (into, off) = listOf(ahead, back).map { chasers.danger(it, isSprinting = false) }
        assertTrue(into > off, "into $into, off $off")
    }

    @Test
    fun `a spear is a danger from farther away`() {
        val rivals = arrayOf(Vec3(-0.5, 64.0, 4.3), Vec3(1.5, 64.0, 4.3))
        val (fists, spears) = listOf(Items.AIR, Items.IRON_SPEAR).map {
            chasers(*rivals, weapon = ItemStack(it)).danger(Vec3.ZERO, isSprinting = false)
        }
        assertTrue(spears > fists, "spears $spears, fists $fists")
    }

    @Test
    fun `a single opponent is no reason to back off`() {
        assertEquals(0.0, chasers(Vec3(0.5, 64.0, 2.5)).danger(ahead, isSprinting = true))
    }

    @Test
    fun `far opponents are no danger yet`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 20.5), Vec3(1.5, 64.0, 20.5))
        assertEquals(0.0, chasers.danger(ahead, isSprinting = true))
    }

    @Test
    fun `hits weigh more with the void behind`() {
        val rivals = arrayOf(Vec3(-0.5, 64.0, 2.5), Vec3(1.5, 64.0, 2.5))
        val open = chasers(*rivals).danger(Vec3.ZERO, isSprinting = false)
        val edge = chasers(*rivals, behind = 3).danger(Vec3.ZERO, isSprinting = false)
        assertTrue(edge > open, "edge $edge, open $open")
    }

    @Test
    fun `nobody backs off where all sides end in the void`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 3.0), Vec3(1.5, 64.0, 3.0), size = 5)
        assertEquals(0.0, chasers.danger(ahead, isSprinting = true))
    }
}
