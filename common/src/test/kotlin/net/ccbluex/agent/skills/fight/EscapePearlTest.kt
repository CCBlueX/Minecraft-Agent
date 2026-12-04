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

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * When a low fighter pearls away from its target to eat.
 *
 * @agent claude-opus-5-5
 */
class EscapePearlTest {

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
}
