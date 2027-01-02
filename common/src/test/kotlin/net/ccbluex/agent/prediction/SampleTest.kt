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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * What is read from a player in one tick.
 */
class SampleTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun player(world: TestWorld = TestWorld.flat(), configure: McPlayer.() -> Unit = {}): Player =
        TestLevel(world).player(TestWorld.feet(0, 1, 0)).apply(configure).toAgent()

    private fun sample(world: TestWorld = TestWorld.flat(), configure: McPlayer.() -> Unit = {}): Sample =
        Sample.of(player(world, configure), tick = 1)

    @Test
    fun `what a player does is seen`() {
        val idle = sample()
        assertFalse(idle.isSneaking || idle.isSprinting || idle.isUsingItem || idle.isHoldingBlock || idle.isSlowed)
        assertTrue(sample { isShiftKeyDown = true }.isSneaking)
        assertTrue(sample { isSprinting = true }.isSprinting)
        assertTrue(sample { setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.STONE)) }.isHoldingBlock)
        assertFalse(sample { setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.SHIELD)) }.isHoldingBlock)
        val eating = object : Player by player() {
            override val isUsingItem = true
        }
        assertTrue(Sample.of(eating, tick = 1).isUsingItem)
        assertEquals(7, sample { hurtTime = 7 }.hurtTime)
        assertEquals(40f, sample { xRot = 40f }.xRot)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `the block below says how slippery the ground is`() {
        for (block in listOf(Blocks.STONE, Blocks.ICE, Blocks.BLUE_ICE, Blocks.SLIME_BLOCK)) {
            val sample = sample(TestWorld.flat().set(0, 0, 0, block.defaultBlockState()))
            assertEquals(block.friction, sample.friction, "$block")
        }
    }

    @Test
    fun `water, ladders and cobwebs slow a player down`() {
        for (block in listOf(Blocks.WATER, Blocks.LADDER, Blocks.COBWEB)) {
            assertTrue(sample(TestWorld.flat().set(0, 1, 0, block.defaultBlockState())).isSlowed, "$block")
        }
        assertFalse(sample(TestWorld.flat().set(0, 1, 0, Blocks.SHORT_GRASS.defaultBlockState())).isSlowed)
    }
}
