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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
internal class BackpackToolTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `a walk through deepslate digs with the pickaxe wherever it lies`() {
        for (slot in listOf(0, 20)) {
            val world = TestWorld().fill(-8, 0, -8, 8, 8, 8, Blocks.DEEPSLATE.defaultBlockState())
                .fill(0, 1, 0, 0, 2, 0, Blocks.AIR.defaultBlockState())
            val body = WalkingBody(world, TestWorld.feet(0, 1, 0))
            body.handle.inventory.setItem(slot, ItemStack(Items.STONE_PICKAXE))
            val ending = body.walkTo(Vec3.atBottomCenterOf(BlockPos(-4, 1, 0)), 0.4)
            assertEquals(Ending.ARRIVED, ending, "pickaxe in slot $slot")
        }
    }
}
