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
import net.ccbluex.agent.skills.craft.GridRecipe
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.CraftingMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.alchemy.Potion
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.component.ItemContainerContents
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Round 3 mock-server extensions: live chat/scoreboard queues, raced auction IDs, shulker-box world containers,
 * consumable buff/chorus/bucket simulation and a 3x3 [CraftingMenu] backed by [GridRecipes].
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound3(private val server: MockSmpServer) {

    val serverMessages = ArrayDeque<String>()
    private val playerChat = ArrayDeque<Pair<String, String>>()
    val scoreboardLines = ArrayList<String>()
    val racedListingIds = HashSet<String>()
    val shulkerContainers = HashMap<BlockPos, Array<McItemStack>>()

    var waterCleansCount = 0
    var buffsConsumedCount = 0
    var chorusTeleportsCount = 0

    private var usingItemTicks = 0
    private var usingItemSlot = -1
    private var usingItemType: Item? = null
    private val crafting = MockCraftingTable(server)

    val isUsingConsumable: Boolean get() = usingItemTicks > 0

    fun drainMessages(): List<String> {
        if (serverMessages.isEmpty()) return emptyList()
        val out = serverMessages.toList()
        serverMessages.clear()
        return out
    }

    fun drainChat(): List<Pair<String, String>> = playerChat.toList().also { playerChat.clear() }

    fun emitChat(sender: String, text: String) {
        playerChat.addLast(sender to text)
    }

    fun emitMessage(text: String) {
        serverMessages.addLast(text)
    }

    fun openCraftingMenu() {
        server.currentMenu = crafting.open()
    }

    fun handleCraftingClick(slotIndex: Int, button: Int, type: ContainerInput) =
        crafting.handleClick(slotIndex, button, type)

    fun closeCrafting() = crafting.close()

    fun isShulkerAt(pos: BlockPos): Boolean =
        server.world.getBlockState(pos).block.id.endsWith("shulker_box")

    fun handleShulkerPlaced(pos: BlockPos, held: McItemStack) {
        val contents = Array(27) { McItemStack.EMPTY }
        held.get(DataComponents.CONTAINER)?.nonEmptyItemCopyStream()?.toList()?.forEachIndexed { i, s ->
            if (i < contents.size) contents[i] = s.copy()
        }
        shulkerContainers[pos] = contents
    }

    fun handleShulkerBroken(pos: BlockPos) {
        val items = shulkerContainers.remove(pos)?.filter { !it.isEmpty }.orEmpty()
        val dropped = McItemStack(Item.of("shulker_box").toMinecraft(), 1)
        if (items.isNotEmpty()) {
            dropped.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items))
        }
        server.mcPlayer.inventory.add(dropped)
    }

    fun tryStartConsumable(slot: Int): Boolean {
        val stack = server.mcPlayer.inventory.getItem(slot)
        if (stack.isEmpty) return false
        val agentItem = stack.item.toAgent()
        val consumable = agentItem == Items.GOLDEN_APPLE ||
            agentItem == Items.ENCHANTED_GOLDEN_APPLE ||
            agentItem == Items.CHORUS_FRUIT ||
            agentItem == Item.of("potion")
        if (!consumable) return false
        if (usingItemTicks == 0 || usingItemType != agentItem) {
            usingItemSlot = slot
            usingItemType = agentItem
            usingItemTicks = 4
        }
        return true
    }

    fun cancelConsumable() {
        usingItemTicks = 0
        usingItemSlot = -1
        usingItemType = null
    }

    fun tickConsumable() {
        if (usingItemTicks <= 0) return
        usingItemTicks--
        if (usingItemTicks > 0) return
        val slot = usingItemSlot
        val type = usingItemType
        cancelConsumable()
        if (slot < 0 || type == null) return
        val stack = server.mcPlayer.inventory.getItem(slot)
        if (stack.isEmpty || stack.item.toAgent() != type) return
        applyConsumableEffect(stack, type)
        stack.shrink(1)
    }

    fun handleUseBucketOrSplash(): Boolean {
        val slot = server.mcPlayer.inventory.selectedSlot
        val held = server.mcPlayer.inventory.getItem(slot)
        if (held.isEmpty) return false
        val item = held.item.toAgent()
        if (item == Items.WATER_BUCKET) return handleWaterBucket(slot)
        if (item == Items.SPLASH_POTION) {
            applyPotionEffects(held)
            held.shrink(1)
            buffsConsumedCount++
            return true
        }
        return false
    }

    private fun handleWaterBucket(slot: Int): Boolean {
        val feet = server.mcPlayer.blockPosition().toAgent()
        val head = feet.above()
        var cleared = false
        for (pos in listOf(feet, head)) {
            val state = server.world.getBlockState(pos)
            if (state.`is`(Blocks.COBWEB)) {
                server.world.set(pos.x, pos.y, pos.z, McBlocks.AIR.defaultBlockState())
                cleared = true
            } else if (state.`is`(Blocks.LAVA)) {
                server.world.set(pos.x, pos.y, pos.z, McBlocks.OBSIDIAN.defaultBlockState())
                cleared = true
            }
        }
        if (cleared) {
            waterCleansCount++
            server.mcPlayer.inventory.setItem(slot, McItemStack(Items.BUCKET.toMinecraft(), 1))
        }
        return cleared
    }

    private fun applyConsumableEffect(stack: McItemStack, type: Item) {
        when (type) {
            Items.GOLDEN_APPLE -> {
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 2400, 0))
                server.mcPlayer.absorptionAmount = maxOf(server.mcPlayer.absorptionAmount, 4f)
                server.mcPlayer.health = (server.mcPlayer.health + 4f).coerceAtMost(server.mcPlayer.maxHealth)
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.REGENERATION, 100, 1))
                buffsConsumedCount++
            }
            Items.ENCHANTED_GOLDEN_APPLE -> {
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 2400, 3))
                server.mcPlayer.absorptionAmount = maxOf(server.mcPlayer.absorptionAmount, 16f)
                server.mcPlayer.health = server.mcPlayer.maxHealth
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.REGENERATION, 400, 1))
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.FIRE_RESISTANCE, 6000, 0))
                server.mcPlayer.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 6000, 0))
                buffsConsumedCount++
            }
            Items.CHORUS_FRUIT -> {
                val tx = server.mcPlayer.x + 6.0
                val tz = server.mcPlayer.z + 6.0
                server.mcPlayer.snapTo(tx, 10.0, tz, server.mcPlayer.yRot, server.mcPlayer.xRot)
                server.mcPlayer.setOnGround(true)
                chorusTeleportsCount++
            }
            else -> {
                applyPotionEffects(stack)
                buffsConsumedCount++
            }
        }
    }

    private fun applyPotionEffects(stack: McItemStack) {
        val contents = stack.get(DataComponents.POTION_CONTENTS) ?: return
        for (effect in contents.allEffects) {
            server.mcPlayer.addEffect(MobEffectInstance(effect.effect, effect.duration, effect.amplifier))
        }
    }

    companion object {
        fun filledShulker(items: List<McItemStack>): McItemStack =
            McItemStack(Item.of("shulker_box").toMinecraft(), 1).apply {
                set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items))
            }

        fun potion(potion: Holder<Potion>, splash: Boolean = false): McItemStack {
            val item = if (splash) Items.SPLASH_POTION else Item.of("potion")
            return PotionContents.createItemStack(item.toMinecraft(), potion)
        }
    }
}

private class MockCraftingTable(private val server: MockSmpServer) {
    private val grid = Array(9) { McItemStack.EMPTY }
    private var result: McItemStack = McItemStack.EMPTY
    private var cursor: McItemStack = McItemStack.EMPTY

    fun open(): CraftingMenu {
        for (i in grid.indices) grid[i] = McItemStack.EMPTY
        result = McItemStack.EMPTY
        cursor = McItemStack.EMPTY
        return object : CraftingMenu {
            override val gridWidth: Int = 3
            override val gridHeight: Int = 3
            override val carried: ItemStack get() = cursor.toAgent()
            override val resultSlot: Slot get() = SimpleCraftSlot(0, result.toAgent(), false, 0)
            override val inputGridSlots: List<Slot>
                get() = List(9) { i -> SimpleCraftSlot(i + 1, grid[i].toAgent(), false, i + 1) }
            override val slots: List<Slot>
                get() = buildList {
                    add(resultSlot)
                    addAll(inputGridSlots)
                    for (inv in 0 until Inventory.INVENTORY_SIZE) {
                        add(SimpleCraftSlot(10 + inv, server.mcPlayer.inventory.getItem(inv).toAgent(), true, inv))
                    }
                }
        }
    }

    fun handleClick(slotIndex: Int, button: Int, type: ContainerInput) {
        if (slotIndex == 0 && !result.isEmpty) {
            if (type == ContainerInput.QUICK_MOVE) {
                server.mcPlayer.inventory.add(result.copy())
            } else if (cursor.isEmpty) {
                cursor = result.copy()
            } else {
                return
            }
            for (i in grid.indices) if (!grid[i].isEmpty) grid[i].shrink(1)
            recomputeResult()
            return
        }
        if (slotIndex == -999) {
            cursor = McItemStack.EMPTY
            return
        }
        if (type == ContainerInput.QUICK_MOVE && slotIndex in 1..9) {
            val stack = grid[slotIndex - 1]
            if (!stack.isEmpty) {
                server.mcPlayer.inventory.add(stack.copy())
                grid[slotIndex - 1] = McItemStack.EMPTY
                recomputeResult()
            }
            return
        }
        handlePickupClick(slotIndex, button)
        recomputeResult()
    }

    fun close() {
        for (i in grid.indices) {
            if (!grid[i].isEmpty) {
                server.mcPlayer.inventory.add(grid[i].copy())
                grid[i] = McItemStack.EMPTY
            }
        }
        if (!cursor.isEmpty) {
            server.mcPlayer.inventory.add(cursor.copy())
            cursor = McItemStack.EMPTY
        }
        result = McItemStack.EMPTY
    }

    private fun handlePickupClick(slotIndex: Int, button: Int) {
        val current = getSlot(slotIndex)
        if (cursor.isEmpty) {
            if (!current.isEmpty) {
                cursor = current.copy()
                setSlot(slotIndex, McItemStack.EMPTY)
            }
            return
        }
        if (button == 1) {
            if (current.isEmpty) {
                setSlot(slotIndex, cursor.copyWithCount(1))
                cursor.shrink(1)
            } else if (McItemStack.isSameItemSameComponents(current, cursor)) {
                current.grow(1)
                cursor.shrink(1)
            }
            return
        }
        if (current.isEmpty) {
            setSlot(slotIndex, cursor.copy())
            cursor = McItemStack.EMPTY
        } else if (McItemStack.isSameItemSameComponents(current, cursor)) {
            current.grow(cursor.count)
            cursor = McItemStack.EMPTY
        } else {
            val prev = current.copy()
            setSlot(slotIndex, cursor.copy())
            cursor = prev
        }
    }

    private fun getSlot(slotIndex: Int): McItemStack = when {
        slotIndex in 1..9 -> grid[slotIndex - 1]
        slotIndex >= 10 -> server.mcPlayer.inventory.getItem(slotIndex - 10)
        else -> McItemStack.EMPTY
    }

    private fun setSlot(slotIndex: Int, stack: McItemStack) {
        when {
            slotIndex in 1..9 -> grid[slotIndex - 1] = stack
            slotIndex >= 10 -> server.mcPlayer.inventory.setItem(slotIndex - 10, stack)
        }
    }

    private fun recomputeResult() {
        val matched = GridRecipes.all.firstOrNull { recipe -> matchesRecipe(recipe) }
        result = if (matched != null) McItemStack(matched.result.toMinecraft(), matched.count) else McItemStack.EMPTY
    }

    private fun matchesRecipe(recipe: GridRecipe): Boolean {
        val w = recipe.width
        val h = recipe.cells.size / w
        return (0 until 9).all { idx ->
            val gx = idx % 3
            val gy = idx / 3
            val cell = if (gx < w && gy < h) recipe.cells[gy * w + gx] else null
            matchesCell(cell, grid[idx])
        }
    }

    private fun matchesCell(expected: Set<Item>?, actual: McItemStack): Boolean =
        if (expected == null) actual.isEmpty else !actual.isEmpty && actual.item.toAgent() in expected

    private class SimpleCraftSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
