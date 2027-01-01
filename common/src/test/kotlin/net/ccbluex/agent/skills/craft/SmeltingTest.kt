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

package net.ccbluex.agent.skills.craft

import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 */
class SmeltingTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `burnTicks excludes nether wood stems, hyphae and planks`() {
        val nonFuels = listOf(
            "crimson_stem",
            "crimson_hyphae",
            "crimson_planks",
            "stripped_crimson_stem",
            "stripped_crimson_hyphae",
            "warped_stem",
            "warped_hyphae",
            "warped_planks",
            "stripped_warped_stem",
            "stripped_warped_hyphae",
        )
        for (id in nonFuels) {
            assertEquals(0, burnTicks(Item.of(id)), "expected $id not to be treated as fuel")
        }
        assertTrue(burnTicks(Items.OAK_LOG) > 0)
        assertTrue(burnTicks(Item.of("oak_planks")) > 0)
        assertTrue(burnTicks(Items.COAL) > 0)
        assertTrue(burnTicks(Items.BLAZE_ROD) > 0)
    }

    @Test
    fun `spreads a batch evenly over the furnaces`() {
        assertEquals(listOf(2, 2, 1), shares(5, 3))
        assertEquals(listOf(5), shares(5, 1))
    }

    @Test
    fun `nextStep ignores nether wood fuel and gathers burnable logs instead`() {
        val carried = mapOf(
            Items.STONE_PICKAXE to 1,
            Items.RAW_IRON to 3,
            Item.of("crimson_planks") to 16,
            Item.of("warped_stem") to 16,
        )
        val step = nextStep(
            items = setOf(Items.IRON_INGOT),
            count = 1,
            carried = carried,
            tableNear = true,
            furnaceNear = true,
        )
        assertEquals(Step.Gather(Resource.LOGS, 6), step)

        val withOak = carried + (Items.OAK_LOG to 2)
        val smelt = assertIs<Step.Smelt>(
            nextStep(
                items = setOf(Items.IRON_INGOT),
                count = 1,
                carried = withOak,
                tableNear = true,
                furnaceNear = true,
            ),
        )
        assertEquals(listOf(Items.OAK_LOG), smelt.fuels)
    }

    @Test
    fun `unsupported pickaxe tier stops safely without throwing`() {
        val plan = Obtaining(emptyMap(), tableNear = true, furnaceNear = false)
        assertNull(plan.pickaxe(0, 0))
        assertIs<Step.Stuck>(plan.pickaxe(4, 0))
    }
}
