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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.world.Level
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class BlazeHuntTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `walks through the fortress until it meets a blaze`() {
        val world = TestWorld().fill(-4, 0, -4, 12, 0, 4, Blocks.NETHERRACK.defaultBlockState())
            .fill(13, 0, -2, 80, 0, 2, Blocks.NETHER_BRICKS.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), Level.NETHER)
        harness.give(Items.IRON_SWORD)
        val blaze = Blaze(EntityTypes.BLAZE, harness.mcLevel).apply { setPos(70.5, 1.0, 0.5) }
        harness.mcLevel.add(blaze)
        harness.registerBlaze(blaze)
        var hasRod = false
        harness.run { hasRod = huntBlazes(targetRods = 1, timeoutTicks = 2_000) }
        assertEquals(true, hasRod)
    }

    @Test
    fun `digs blocks to bridge with before it sets off`() {
        val world = TestWorld().fill(-6, 0, -6, 6, 6, 6, Blocks.NETHERRACK.defaultBlockState())
            .fill(-1, 1, -1, 1, 2, 1, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), Level.NETHER)
        harness.give(Items.IRON_PICKAXE)
        harness.run { digBridgeBlocks() }
        assertTrue(harness.mcPlayer.inventory.countItem(Items.NETHERRACK) >= 48)
    }
}
