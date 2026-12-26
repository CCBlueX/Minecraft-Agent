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

package net.ccbluex.agent.math

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Keys pressed for one view and turned onto another. A run lost its way at every diagonal the turn had no keys for.
 *
 * @agent claude-opus-5-6
 */
class InputExtensionsTest {

    @Test
    fun `there are keys for every way at every turn`() {
        for (degrees in -720..720) {
            val view = 10f + degrees / 4f
            for (forward in -1..1) {
                for (strafe in -1..1) {
                    val keys = getDirectionalInputForYRot(forward, strafe, 10f, view).turned(10f, view)
                    assertEquals(forward to strafe, keys.forwardImpulse to keys.strafeImpulse, "turned by $degrees / 4")
                }
            }
        }
    }
}
