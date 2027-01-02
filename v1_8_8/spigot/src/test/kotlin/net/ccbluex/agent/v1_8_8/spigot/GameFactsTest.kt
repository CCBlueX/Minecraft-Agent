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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.server.v1_8_R3.BlockPosition
import net.minecraft.server.v1_8_R3.ContainerFurnace
import net.minecraft.server.v1_8_R3.DispenserRegistry
import net.minecraft.server.v1_8_R3.IBlockData
import net.minecraft.server.v1_8_R3.IChunkProvider
import net.minecraft.server.v1_8_R3.InventorySubcontainer
import net.minecraft.server.v1_8_R3.PlayerInventory
import net.minecraft.server.v1_8_R3.World
import sun.reflect.ReflectionFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.server.v1_8_R3.Block as McBlock
import net.minecraft.server.v1_8_R3.Blocks as McBlocks
import net.minecraft.server.v1_8_R3.Enchantment as McEnchantment
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems

/**
 * What the library knows of 1.8's data comes from the server's code.
 *
 * @agent claude-opus-5-6
 */
class GameFactsTest {

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    private fun stack(id: String) = Item.of(id).getDefaultInstance()

    @Test
    fun `enchantments have the facts of 1_8`() {
        val sharpness = Enchantment.of("sharpness")
        assertEquals(5, sharpness.maxLevel)
        assertEquals(3, Enchantment.of("lure").maxLevel)
        assertTrue(sharpness.canEnchant(stack("diamond_sword")))
        assertFalse(sharpness.canEnchant(stack("bow")))
        assertFalse(Enchantment.areCompatible(sharpness, Enchantment.of("smite")))
        assertFalse(Enchantment.areCompatible(Enchantment.of("fortune"), Enchantment.of("silk_touch")))
        assertTrue(Enchantment.areCompatible(sharpness, Enchantment.of("looting")))
        assertEquals(0, Enchantment.of("mending").maxLevel)
    }

    @Test
    fun `reads enchantments by their modern names`() {
        val sword = McItemStack(McItems.DIAMOND_SWORD, 1).apply { addEnchantment(McEnchantment.LOOT_BONUS_MOBS, 3) }
        val view = StackView.of(sword)
        assertEquals(mapOf(Enchantment.of("looting") to 3), view.enchantments)
        assertEquals(3, view.getEnchantmentLevel(Enchantment.of("looting")))
    }

    @Test
    fun `gear tells what repairs it on 1_8`() {
        assertTrue(stack("iron_boots").isValidRepairItem(stack("iron_ingot")))
        assertFalse(stack("iron_boots").isValidRepairItem(stack("diamond")))
    }

    @Test
    fun `a furnace tells what it smelts on 1_8`() {
        val inventory = PlayerInventory(null)
        val menu = ContainerFurnace(inventory, InventorySubcontainer("furnace", true, 3)).toAgent(inventory)
        assertTrue((menu as FurnaceMenu).canSmelt(stack("potato")))
        assertFalse(menu.canSmelt(stack("diamond_sword")))
    }

    @Test
    fun `a crop stands where 1_8 lets it`() {
        val world = worldOf(
            BlockPosition(0, 9, 0) to McBlocks.SAND,
            BlockPosition(1, 9, 0) to McBlocks.WATER,
            BlockPosition(0, 9, 5) to McBlocks.SAND,
            BlockPosition(4, 9, 0) to McBlocks.STONE,
            BlockPosition(5, 9, 0) to McBlocks.WATER,
        )
        val level = LevelView.of(world)
        val cane = Blocks.SUGAR_CANE.defaultBlockState()
        assertTrue(cane.canSurvive(level, BlockPos(0, 10, 0)))
        assertFalse(cane.canSurvive(level, BlockPos(0, 10, 5)), "grew without water")
        assertFalse(cane.canSurvive(level, BlockPos(4, 10, 0)), "grew on stone")
    }

    /**
     * A world that only knows [placed]; the real constructor wants a whole server.
     */
    private fun worldOf(vararg placed: Pair<BlockPosition, McBlock>): World {
        val constructor = ReflectionFactory.getReflectionFactory()
            .newConstructorForSerialization(BlocksOnly::class.java, Any::class.java.getDeclaredConstructor())
        return (constructor.newInstance() as BlocksOnly).apply { blocks = placed.toMap() }
    }

    private class BlocksOnly : World(null, null, null, null, false, null, null) {
        var blocks: Map<BlockPosition, McBlock> = emptyMap()

        override fun getType(pos: BlockPosition): IBlockData = (blocks[pos] ?: McBlocks.AIR).blockData

        override fun k(): IChunkProvider? = null

        override fun q(): Int = 0
    }

    @Test
    fun `tells the items apart that share the dye of 1_8`() {
        for ((data, id) in mapOf(0 to "ink_sac", 3 to "cocoa_beans", 4 to "lapis_lazuli", 15 to "bone_meal")) {
            assertEquals(Item.of(id), StackView.of(McItemStack(McItems.DYE, 1, data)).item)
            assertEquals(data, (stack(id) as StackView).handle.data)
        }
    }

    @Test
    fun `crafts one rocket at a time on 1_8`() {
        assertEquals(1, GridRecipes.of(Items.FIREWORK_ROCKET).single().count)
    }

    @Test
    fun `fuels burn as long as on 1_8`() {
        val ticks = mapOf("coal" to 1_600, "lava_bucket" to 20_000, "oak_planks" to 300, "oak_boat" to 0)
        assertEquals(ticks, ticks.mapValues { (id, _) -> Item.of(id).burnDuration })
    }

    @Test
    fun `potions brew as on 1_8`() {
        val awkward = stack("potion").brewedWith(Items.NETHER_WART)
        assertEquals("minecraft:awkward", awkward.potionId)
        val strength = awkward.brewedWith(Items.BLAZE_POWDER)
        assertEquals(listOf("minecraft:strength"), strength.potionEffects.orEmpty().map { it.effect.id })
        assertEquals(1, strength.brewedWith(Item.of("glowstone_dust")).potionEffects.orEmpty().single().amplifier)
        assertEquals(Items.SPLASH_POTION, strength.brewedWith(Items.GUNPOWDER).item)
        assertTrue(awkward.brewedWith(Items.DIAMOND).isEmpty)
        assertTrue(awkward.brewedWith(Item.of("redstone")).isEmpty)
    }

    @Test
    fun `blocks tell how much of a blast they stop on 1_8`() {
        val resistance = mapOf("end_stone" to 9f, "cobblestone" to 6f, "obsidian" to 1_200f)
        assertEquals(resistance, resistance.mapValues { (id, _) -> Block.of(id).explosionResistance })
    }

    @Test
    fun `tells anvils and what an enchanting table takes on 1_8`() {
        assertTrue(Block.of("anvil").`is`(BlockTags.ANVIL))
        assertTrue(stack("diamond_sword").isEnchantable)
        assertFalse(stack("lapis_lazuli").isEnchantable)
    }
}
