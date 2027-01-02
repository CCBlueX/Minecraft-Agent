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

package net.ccbluex.agent.skills.fight.arena

import net.ccbluex.agent.skills.TestInventories
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** @agent claude-opus-5-6 */
class ArenaTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `the same seed plays the same bout in every scenario`() {
        for (scenario in Scenario.ALL) {
            assertEquals(Arena(scenario, 1).fight(), Arena(scenario, 1).fight(), scenario.name)
        }
    }

    @Test
    fun `a hard bot beats a normal one in a sword duel`() {
        val duel = Scenario.ALL.first { it.name == "sword_1v1" }
        assertTrue((1L..10L).count { Arena(duel, it).fight().won } >= 9)
    }

    @Test
    fun `hands click a tick after they let go`() {
        for (scenario in Scenario.ALL) for (seed in 1L..4L) {
            val arena = Arena(scenario, seed, isNative = false).also(Arena::fight)
            val clashes = arena.fighters.filterNot { it.side.isScripted }.sumOf(Fighter::clashes)
            assertEquals(0, clashes, "${scenario.name} $seed")
        }
    }
}
