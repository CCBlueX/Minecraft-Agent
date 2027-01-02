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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Simulated smoker/furnace menu backing [MockSmpMenus] for kelp drying, auto-refueling and hopper-fed collection
 * chests.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpFurnace(server: MockSmpServer) : MockStation(server, size = 3, keepsItems = true) {

    private var ticksPerItem = 6
    private var progress = 0
    internal var stationPos: BlockPos? = null

    fun at(pos: BlockPos, isFast: Boolean): MockSmpFurnace = apply {
        stationPos = pos
        ticksPerItem = if (isFast) 3 else 6
        progress = 0
    }

    override fun view(): ContainerMenu = object : View(), FurnaceMenu {
        override fun canSmelt(stack: ItemStack): Boolean = stack.item in SMELTED
    }

    fun tick() {
        val (input, fuel, result) = items
        val smelted = SMELTED[input.item.toAgent()]
        progress = if (input.isEmpty || fuel.isEmpty || smelted == null) 0 else progress + 1
        if (smelted != null && progress >= ticksPerItem) {
            progress = 0
            input.shrink(1)
            if (result.isEmpty) {
                items[2] = McItemStack(smelted.toMinecraft(), 1)
            } else if (result.item == smelted.toMinecraft()) {
                result.grow(1)
            }
        }
        drainToHopperChest()
    }

    private fun drainToHopperChest() {
        val hopperPos = stationPos?.below() ?: return
        val result = items[2]
        val hopper = server.world.getBlockState(hopperPos)
        if (result.isEmpty || hopper.block.id != "minecraft:hopper") return
        val chestPos = hopperPos.relative(hopper.getOptionalValue(BlockStateProperties.FACING) ?: Direction.DOWN)
        if (!server.world.getBlockState(chestPos).`is`(Blocks.CHEST)) return
        val chest = server.chests.computeIfAbsent(chestPos) { emptyContainer() }
        val same = chest.firstOrNull { !it.isEmpty && it.item == result.item && it.count < it.maxStackSize }
        val free = chest.indexOfFirst { it.isEmpty }
        when {
            same != null -> same.grow(1)
            free >= 0 -> chest[free] = McItemStack(result.item, 1)
            else -> return
        }
        result.shrink(1)
    }

    private companion object {
        private val SMELTED = mapOf(
            Items.KELP to Items.DRIED_KELP,
            Items.RAW_IRON to Items.IRON_INGOT,
            Item.of("ancient_debris") to Item.of("netherite_scrap"),
        )
    }
}
