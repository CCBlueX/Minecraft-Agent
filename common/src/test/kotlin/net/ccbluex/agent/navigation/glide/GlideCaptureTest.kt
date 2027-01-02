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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.core.component.DataComponents
import net.minecraft.util.Unit
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What a player can glide with.
 *
 * @agent claude-opus-5-6
 */
class GlideCaptureTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private fun capture(slot: EquipmentSlot, stack: ItemStack) =
        TestLevel(TestWorld.flat()).player(TestWorld.feet(0, 1, 0))
            .let { player ->
                player.setItemSlot(slot, stack)
                TestBody(player).context().captureGlide()
            }

    @Test
    fun `an elytra glides on the chest only`() {
        assertEquals(431 * 20, assertNotNull(capture(EquipmentSlot.CHEST, ItemStack(Items.ELYTRA))).glideTicks)
        assertNull(capture(EquipmentSlot.HEAD, ItemStack(Items.ELYTRA)))
        assertNull(capture(EquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE)))
    }

    @Test
    fun `any item that glides does so where it is worn`() {
        val hat = ItemStack(Items.CARVED_PUMPKIN)
        assertNull(capture(EquipmentSlot.HEAD, hat.copy()))
        hat.set(DataComponents.GLIDER, Unit.INSTANCE)
        assertEquals(Int.MAX_VALUE, assertNotNull(capture(EquipmentSlot.HEAD, hat)).glideTicks)
    }
}
