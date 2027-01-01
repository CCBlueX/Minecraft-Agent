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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.tick.waitTicks
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A walk that ends on a bridge it builds leaves the player standing there.
 *
 * @agent claude-opus-5-6
 */
class BridgeEndTest {

    private fun atLedge(): SpeedrunHarness {
        val world = TestWorld().fill(-4, -20, -4, 8, -18, 4, Blocks.STONE.defaultBlockState())
            .fill(-4, -18, -3, 0, 0, 3, Blocks.STONE.defaultBlockState())
        return SpeedrunHarness(world, BlockPos(0, 1, 0)).apply { give(Items.COBBLESTONE, 32) }
    }

    @Test
    fun `stands on the last block when it arrives`() {
        for (length in 1..3) {
            for (radius in listOf(0.15, 0.5, 1.0)) {
                val harness = atLedge()
                val goal = Vec3.atBottomCenterOf(BlockPos(length, 1, 0))
                val ending = harness.run { goTo(goal, radius).also { waitTicks(20) } }
                assertEquals(Ending.ARRIVED, ending)
                assertEquals(1.0, harness.mcPlayer.y, "bridge of $length, radius $radius")
            }
        }
    }

    @Test
    fun `holds on to the edge when it is stopped`() {
        for (rise in listOf(0, 2)) {
            for (ticks in 2..80) {
                val harness = atLedge()
                harness.run {
                    navigator.moveTo(Vec3.atBottomCenterOf(BlockPos(4, 1 + rise, 0)), 0.5)
                    waitTicks(ticks)
                    navigator.stop()
                    waitTicks(20)
                }
                assertTrue(harness.mcPlayer.y >= 1.0, "stopped after $ticks ticks, rising $rise")
            }
        }
    }
}
