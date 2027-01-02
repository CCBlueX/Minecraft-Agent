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

import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.TestInventories.stack
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Items
import java.lang.reflect.Proxy
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Weapons under 1.9 rules, as CubeCraft SkyWars loot hands them out: hit damage times attack speed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class WeaponsTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `damage per second follows the vanilla weapon stats`() {
        assertEquals(6.4, stack(Items.WOODEN_SWORD).damagePerSecond(), 1e-6)
        assertEquals(11.2, stack(Items.DIAMOND_SWORD).damagePerSecond(), 1e-6)
        assertEquals(9.0, stack(Items.DIAMOND_AXE).damagePerSecond(), 1e-6)
        assertEquals(0.0, stack(Items.STICK).damagePerSecond(), 1e-6)
    }

    @Test
    fun `a stone axe beats a wooden sword, an iron sword beats a diamond axe`() {
        assertTrue(stack(Items.STONE_AXE).damagePerSecond() > stack(Items.WOODEN_SWORD).damagePerSecond())
        assertTrue(stack(Items.IRON_SWORD).damagePerSecond() > stack(Items.DIAMOND_AXE).damagePerSecond())
    }

    @Test
    fun `hands prefers sword in old combat and includes spears under cooldown combat`() {
        val inventory = TestInventories.of(stack(Items.WOODEN_SWORD), stack(Items.STONE_AXE))
        val body = body(inventory)
        assertEquals(1, Hands(body, oldCombat = false).primary())
        assertEquals(0, Hands(body, oldCombat = true).primary())

        inventory.setItem(0, stack(Items.NETHERITE_SPEAR))
        inventory.setItem(1, stack(Items.MACE))
        assertEquals(0, Hands(body, oldCombat = false).primary())
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `who attacks faster with a bare hand takes the axe`() {
        val inventory = TestInventories.of(stack(Items.IRON_SWORD), stack(Items.DIAMOND_AXE))
        val weapons = listOf(4.0, 8.0).map { Hands(body(inventory, attackSpeed = it), oldCombat = false).primary() }
        assertEquals(listOf(0, 1), weapons)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a spear is what stabs and charges, whatever it is called`() {
        val spear = McItemStack(Items.IRON_SPEAR)
        val lance = McItemStack(Items.IRON_SWORD)
        lance.set(DataComponents.PIERCING_WEAPON, spear.get(DataComponents.PIERCING_WEAPON))
        assertEquals(listOf(false, false), lance.toAgent().let { listOf(it.isSpear, it.isBlade) })
        lance.set(DataComponents.KINETIC_WEAPON, spear.get(DataComponents.KINETIC_WEAPON))
        assertEquals(listOf(true, false), lance.toAgent().let { listOf(it.isSpear, it.isBlade) })
        spear.remove(DataComponents.PIERCING_WEAPON)
        assertEquals(listOf(false, true), spear.toAgent().let { listOf(it.isSpear, it.isBlade) })
        assertEquals(listOf(false, true), stack(Items.IRON_SWORD).let { listOf(it.isSpear, it.isBlade) })
    }

    private fun body(inventory: Inventory, attackSpeed: Double = 4.0): AgentBody {
        val playerProxy = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getInventory" -> inventory
                "getAttributeBaseValue" -> attackSpeed
                else -> null
            }
        } as Player
        return Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "isCombat1_8" -> false
                "getPlayer" -> playerProxy
                else -> null
            }
        } as AgentBody
    }
}
