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
import net.ccbluex.agent.navigation.WalkingBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.Input
import net.minecraft.world.item.ItemStack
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
internal class BridgeEndTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun atLedge(): WalkingBody {
        val world = TestWorld().fill(-4, -20, -4, 8, -18, 4, Blocks.STONE.defaultBlockState())
            .fill(-4, -18, -3, 0, 0, 3, Blocks.STONE.defaultBlockState())
        return WalkingBody(world, TestWorld.feet(0, 1, 0)).apply {
            handle.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 32))
        }
    }

    @Test
    fun `stands on the last block when it arrives`() {
        for (length in 1..3) {
            for (radius in listOf(0.15, 0.5, 1.0)) {
                val body = atLedge()
                val ending = body.walkTo(Vec3.atBottomCenterOf(BlockPos(length, 1, 0)), radius)
                repeat(20) { body.tick() }
                assertEquals(Ending.ARRIVED, ending, "bridge of $length, radius $radius, at ${body.handle.position()}")
                assertEquals(1.0, body.handle.y, "bridge of $length, radius $radius")
            }
        }
    }

    @Test
    fun `holds on to the edge when it is stopped`() {
        for (ticks in 10..90 step 2) {
            val body = atLedge()
            body.navigator.moveTo(Vec3.atBottomCenterOf(BlockPos(4, 1, 0)), 0.5)
            repeat(ticks) { body.tick() }
            body.navigator.stop()
            repeat(20) { body.tick() }
            assertTrue(body.handle.y >= 1.0, "stopped after $ticks ticks")
        }
    }

    @Test
    fun `leaves the keys alone once something else moves the player`() {
        for (ticks in 10..90 step 2) {
            val body = atLedge()
            body.navigator.moveTo(Vec3.atBottomCenterOf(BlockPos(4, 1, 0)), 0.5)
            repeat(ticks) { body.tick() }
            body.navigator.halt()
            assertEquals(Input.EMPTY, body.navigator.input, "halted after $ticks ticks")
        }
    }
}
