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

import kotlin.test.Test
import kotlin.test.assertEquals
import net.minecraft.util.Mth as MinecraftMth

/**
 * @agent claude-opus-5-6
 */
class MthTest {

    @Test
    fun `sine and cosine are the game's`() {
        val quadrants = (-8..8).map { it * Math.PI / 2 }
        val turns = (-720_000..720_000).map { it / 1000f * Mth.DEG_TO_RAD.toDouble() }
        for (angle in quadrants + turns) {
            assertEquals(MinecraftMth.sin(angle), Mth.sin(angle), "sin($angle)")
            assertEquals(MinecraftMth.cos(angle), Mth.cos(angle), "cos($angle)")
        }
    }
}
