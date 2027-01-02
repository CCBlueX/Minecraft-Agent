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
import net.ccbluex.agent.skills.stations.blocksNear
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.alchemy.Potion
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.component.ItemContainerContents
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * What items do in the hand, what blocks drop and what shulker boxes hold.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpItems(private val server: MockSmpServer) {

    val shulkerContainers = HashMap<BlockPos, Array<McItemStack>>()
    var waterCleansCount = 0
    var buffsConsumedCount = 0
    var chorusTeleportsCount = 0
    var waterBottlesFilled = 0
    var wartHarvested = 0

    private val player get() = server.mcPlayer
    private var consumed: McItemStack = McItemStack.EMPTY
    private var consumeTicks = 0

    val isConsuming: Boolean get() = consumeTicks > 0

    fun tick() {
        if (consumeTicks <= 0 || --consumeTicks > 0 || consumed.isEmpty) return
        consume(consumed)
        consumed.shrink(1)
    }

    fun startConsuming(stack: McItemStack): Boolean {
        if (stack.item.toAgent() !in CONSUMABLES) return false
        if (!isConsuming || stack !== consumed) consumeTicks = 4
        consumed = stack
        return true
    }

    fun stopConsuming() {
        consumeTicks = 0
    }

    fun use(held: McItemStack): Boolean = when (held.item.toAgent()) {
        Items.WATER_BUCKET -> pourWater()
        Items.SPLASH_POTION -> {
            drink(held)
            held.shrink(1)
            true
        }
        Item.of("glass_bottle") -> fillBottle(held)
        else -> false
    }

    fun placeShulker(pos: BlockPos, held: McItemStack) {
        val contents = emptyContainer()
        held.get(DataComponents.CONTAINER)?.nonEmptyItemCopyStream()?.toList()
            ?.forEachIndexed { slot, stack -> contents[slot] = stack }
        shulkerContainers[pos] = contents
    }

    fun drop(pos: BlockPos, blockId: String, broken: Int) {
        if (blockId.endsWith("shulker_box")) return pickUpShulker(pos)
        when (val name = blockId.substringAfter(':')) {
            "player_head" -> server.graveLoot.remove(pos)?.forEach(player.inventory::add)
            "bamboo", "sugar_cane" -> server.giveItem(Item.of(name), maxOf(2, broken))
            "cactus" -> server.giveItem(Items.CACTUS, broken)
            "nether_wart" -> {
                server.giveItem(Items.NETHER_WART, 3)
                wartHarvested++
            }
            else -> DROPS[name]?.let { (item, count) -> server.giveItem(item, count) }
        }
    }

    private fun pickUpShulker(pos: BlockPos) {
        val contents = shulkerContainers.remove(pos).orEmpty().filter { !it.isEmpty }
        player.inventory.add(if (contents.isEmpty()) emptyShulker() else filledShulker(contents))
    }

    private fun fillBottle(held: McItemStack): Boolean {
        val water = server.agent.body.level.blocksNear(player.blockPosition().toAgent(), 5.0, 1) { pos, _ ->
            server.agent.body.level.getFluidState(pos).let { it.type == Fluid.WATER && it.isSource }
        }
        if (water.isEmpty()) return false
        held.shrink(1)
        player.inventory.add(potion(Potions.WATER))
        waterBottlesFilled++
        return true
    }

    private fun pourWater(): Boolean {
        val feet = player.blockPosition().toAgent()
        var isCleared = false
        for (pos in listOf(feet, feet.above())) {
            val state = server.world.getBlockState(pos)
            val left = when {
                state.`is`(Blocks.COBWEB) -> McBlocks.AIR
                state.`is`(Blocks.LAVA) -> McBlocks.OBSIDIAN
                else -> continue
            }
            server.world.set(pos.x, pos.y, pos.z, left.defaultBlockState())
            isCleared = true
        }
        if (isCleared) {
            waterCleansCount++
            player.inventory.setItem(player.inventory.selectedSlot, McItemStack(Items.BUCKET.toMinecraft(), 1))
        }
        return isCleared
    }

    private fun consume(stack: McItemStack) {
        when (stack.item.toAgent()) {
            Items.CHORUS_FRUIT -> {
                player.snapTo(player.x + 6.0, 10.0, player.z + 6.0, player.yRot, player.xRot)
                player.setOnGround(true)
                chorusTeleportsCount++
            }
            Items.GOLDEN_APPLE -> eatApple(
                absorption = 4f,
                healing = 4f,
                MobEffectInstance(MobEffects.ABSORPTION, 2400, 0),
                MobEffectInstance(MobEffects.REGENERATION, 100, 1),
            )
            Items.ENCHANTED_GOLDEN_APPLE -> eatApple(
                absorption = 16f,
                healing = player.maxHealth,
                MobEffectInstance(MobEffects.ABSORPTION, 2400, 3),
                MobEffectInstance(MobEffects.REGENERATION, 400, 1),
                MobEffectInstance(MobEffects.FIRE_RESISTANCE, 6000, 0),
                MobEffectInstance(MobEffects.RESISTANCE, 6000, 0),
            )
            else -> drink(stack)
        }
    }

    private fun eatApple(absorption: Float, healing: Float, vararg effects: MobEffectInstance) {
        effects.forEach(player::addEffect)
        player.absorptionAmount = maxOf(player.absorptionAmount, absorption)
        player.health = minOf(player.health + healing, player.maxHealth)
        buffsConsumedCount++
    }

    private fun drink(stack: McItemStack) {
        stack.get(DataComponents.POTION_CONTENTS)?.allEffects?.forEach { player.addEffect(MobEffectInstance(it)) }
        buffsConsumedCount++
    }

    companion object {
        private val CONSUMABLES =
            setOf(Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.CHORUS_FRUIT, Item.of("potion"))
        private val DROPS = mapOf(
            "wheat" to (Items.WHEAT to 2),
            "dirt" to (Items.COBBLESTONE to 1),
            "grass_block" to (Items.COBBLESTONE to 1),
            "stone" to (Items.COBBLESTONE to 1),
            "nether_quartz_ore" to (Item.of("quartz") to 2),
            "nether_gold_ore" to (Item.of("gold_nugget") to 4),
            "chorus_flower" to (Items.CHORUS_FRUIT to 2),
            "chorus_plant" to (Items.CHORUS_FRUIT to 1),
        )

        fun filledShulker(items: List<McItemStack>): McItemStack =
            emptyShulker().apply { set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items)) }

        private fun emptyShulker() = McItemStack(Item.of("shulker_box").toMinecraft(), 1)

        fun potion(potion: Holder<Potion>, splash: Boolean = false): McItemStack {
            val item = if (splash) Items.SPLASH_POTION else Item.of("potion")
            return PotionContents.createItemStack(item.toMinecraft(), potion)
        }
    }
}
