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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.WalkingBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
internal class TellyTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2, 4, 8, 16])
    fun `runs over blocks the server has not answered for`(answerTicks: Int) {
        val stone = Blocks.STONE.defaultBlockState()
        val world = TestWorld().fill(-2, 0, -1, 0, 0, 1, stone).fill(21, 0, -1, 24, 0, 1, stone)
            .fill(-4, -20, -4, 28, -20, 4, stone)
        val options = Options(canPlace = true, bridging = Bridging.TELLY)
        val body = WalkingBody(world, TestWorld.feet(-1, 1, 0), options)
        body.answerTicks = answerTicks
        body.handle.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 64))

        var lowest = Double.MAX_VALUE
        val ending = body.walkTo(Vec3(22.5, 1.0, 0.5), radius = 0.5) { lowest = minOf(lowest, body.handle.y) }
        assertEquals(1.0, lowest, "fell")
        assertEquals(Ending.ARRIVED, ending)
        assertEquals(20, 64 - body.handle.inventory.getItem(0).count)
    }
}
