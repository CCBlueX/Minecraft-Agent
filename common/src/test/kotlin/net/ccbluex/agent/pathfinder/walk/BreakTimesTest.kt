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

package net.ccbluex.agent.pathfinder.walk

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.core.registries.Registries
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Blocks take as long as the game says for the player that mines them.
 *
 * @agent claude-opus-5-6
 */
class BreakTimesTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val states = listOf(
        Blocks.STONE, Blocks.DIRT, Blocks.OAK_LOG, Blocks.OBSIDIAN, Blocks.WOOL.red(), Blocks.BEDROCK,
        Blocks.SHORT_GRASS,
    ).map { it.defaultBlockState() }

    private fun player(world: TestWorld = TestWorld.flat()) = TestLevel(world).player(TestWorld.feet(0, 1, 0))

    private fun Player.hold(stack: ItemStack) = apply {
        mainHandItem.forEachModifier(EquipmentSlot.MAINHAND) { attribute, modifier ->
            getAttribute(attribute)?.removeModifier(modifier)
        }
        inventory.setSelectedItem(stack)
        stack.forEachModifier(EquipmentSlot.MAINHAND) { attribute, modifier ->
            getAttribute(attribute)?.addTransientModifier(modifier)
        }
    }

    private fun Player.with(effect: Holder<MobEffect>, amplifier: Int = 0) =
        apply { addEffect(MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, amplifier)) }

    private fun Player.efficient() = ItemStack(Items.IRON_PICKAXE).apply {
        val enchantments = level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        enchant(enchantments.getOrThrow(Enchantments.EFFICIENCY), 3)
    }

    private fun assertAsInGame(player: Player) {
        val tools = listOf(ItemStack(Items.IRON_SHOVEL), player.efficient(), ItemStack.EMPTY)
        val times = BreakTimes.capture(player.toAgent(), tools.map { it.toAgent() })
        val best = states.map { state ->
            tools.minOf { tool ->
                val progress = player.hold(tool).let { state.getDestroyProgress(it, it.level(), BlockPos.ZERO) }
                if (progress > 0f) maxOf(1.0, ceil(1.0 / progress)) else Double.POSITIVE_INFINITY
            }
        }
        assertEquals(best, states.map { times.applyAsDouble(it.toAgent()) })
    }

    @Test
    fun `plain player`() {
        assertAsInGame(player())
        val player = player()
        assertAsInGame(player.hold(player.efficient()))
    }

    @Test
    fun effects() {
        assertAsInGame(player().with(MobEffects.HASTE, 1))
        assertAsInGame(player().with(MobEffects.HASTE).with(MobEffects.CONDUIT_POWER, 2))
        for (amplifier in 0..4) assertAsInGame(player().with(MobEffects.MINING_FATIGUE, amplifier))
    }

    @Test
    fun attributes() {
        for (speed in listOf(0.0, 0.5, 3.0)) {
            val player = player()
            player.getAttribute(Attributes.BLOCK_BREAK_SPEED)?.baseValue = speed
            assertAsInGame(player)
        }
        val efficient = player()
        efficient.getAttribute(Attributes.MINING_EFFICIENCY)?.baseValue = 20.0
        assertAsInGame(efficient)
    }

    @Test
    fun `a tool that was just put away`() {
        val player = player()
        player.getAttribute(Attributes.MINING_EFFICIENCY)?.baseValue = 5.0
        val tools = listOf(player.efficient().toAgent(), ItemStack.EMPTY.toAgent())
        fun times() = BreakTimes.capture(player.toAgent(), tools).let { times ->
            states.map { times.applyAsDouble(it.toAgent()) }
        }
        val before = times()
        player.hold(player.efficient())
        assertEquals(before, times())
        player.inventory.setSelectedItem(ItemStack.EMPTY)
        assertEquals(before, times())
    }

    @Test
    fun `a player that cannot break anything`() {
        val player = player()
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED)?.baseValue = 0.0
        val times = BreakTimes.capture(player.toAgent(), listOf(player.efficient().toAgent()))
        val hard = states - Blocks.SHORT_GRASS.defaultBlockState()
        assertTrue(hard.all { times.applyAsDouble(it.toAgent()).isInfinite() })
    }

    @Test
    fun `under water`() {
        val water = TestWorld.flat().fill(-1, 1, -1, 1, 3, 1, Blocks.WATER.defaultBlockState())
        for (speed in listOf(0.2, 0.7)) {
            val player = player(water)
            player.getAttribute(Attributes.SUBMERGED_MINING_SPEED)?.baseValue = speed
            player.baseTick()
            player.setOnGround(true)
            assertAsInGame(player)
        }
    }
}
