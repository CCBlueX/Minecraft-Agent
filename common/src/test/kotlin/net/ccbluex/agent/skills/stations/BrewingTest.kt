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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockSmpItems
import net.ccbluex.agent.skills.games.smp.MockSmpServer
import net.ccbluex.agent.skills.games.smp.Base
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.item.isPotionOf
import net.ccbluex.agent.skills.games.smp.place
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.level.block.NetherWartBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class BrewingTest {

    @Test
    fun `brews splash potions of fire resistance, strength and speed from raw materials`() {
        val server = homeServer()
        server.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(300, 10, 301))
        server.giveItem(Items.BLAZE_ROD, 2)
        server.giveItem(Items.NETHER_WART, 4)
        server.giveItem(Item.of("magma_cream"), 2)
        server.giveItem(Item.of("sugar"), 2)
        server.giveItem(Item.of("redstone"), 2)
        server.giveItem(Item.of("glowstone_dust"), 2)
        server.giveItem(Items.GUNPOWDER, 4)
        server.giveWaterBottles(9)

        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(Brewing()))
        server.runFor(smp, 260)

        val strength = server.splashPotions(MobEffects.STRENGTH)
        val speed = server.splashPotions(MobEffects.SPEED)
        assertTrue(smp.done("Brewing") >= 9, "brewed 3 batches, got ${smp.done("Brewing")}")
        assertTrue(server.splashPotions(MobEffects.FIRE_RESISTANCE).size >= 3)
        assertTrue(strength.size >= 3, "got ${strength.size} of strength")
        assertTrue(speed.size >= 3, "got ${speed.size} of speed")
        assertTrue((strength + speed).all(::isLevelTwo), "upgraded strength and speed to II")
        assertEquals(0, server.combatTagViolations)
    }

    @Test
    fun `fills its bottles at water and replants the wart it harvests`() {
        val server = homeServer()
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(301, 10, 300))
        server.place(McBlocks.BREWING_STAND, BlockPos(302, 10, 300))
        server.place(McBlocks.WATER, BlockPos(300, 9, 302))
        val wart = List(3) { BlockPos(298, 10, 300 + it) }
        for (pos in wart) {
            server.place(McBlocks.SOUL_SAND, pos.below())
            server.world.set(pos.x, pos.y, pos.z, RIPE_WART)
        }
        server.giveItem(Items.GLASS, 6)
        server.giveItem(Items.BLAZE_ROD, 1)
        server.giveItem(Item.of("magma_cream"), 1)

        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(plainFireResistance()))
        server.runFor(smp, 220)

        assertTrue(server.items.waterBottlesFilled >= 3, "filled ${server.items.waterBottlesFilled} bottles")
        assertTrue(server.items.wartHarvested >= 1, "harvested ${server.items.wartHarvested} wart")
        assertTrue(wart.all { server.world.getBlockState(it).block.id == "minecraft:nether_wart" }, "replanted")
        assertTrue(server.fireResistances() >= 3, "brewed ${server.fireResistances()} potions")
        assertEquals(0.0, server.shopSpent, 1e-6)
    }

    @Test
    fun `brews without blaze powder where stands need none`() {
        val server = homeServer()
        server.world.mechanics = Mechanics.V1_8
        server.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        server.giveItem(Items.NETHER_WART, 1)
        server.giveItem(Item.of("magma_cream"), 1)
        server.giveWaterBottles(3)
        assertTrue(plainFireResistance().canUse(server.agent, HOME))

        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(plainFireResistance()))
        server.runFor(smp, 160)

        assertTrue(server.fireResistances() >= 3, "brewed ${server.fireResistances()} potions")
        assertTrue(smp.done("Brewing") >= 3)
    }

    /** @agent gemini-4-neon */
    @Test
    fun `brews awkward potions regardless of display name and ignores mundane ones`() {
        val server = homeServer()
        server.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        server.giveItem(Items.BLAZE_POWDER, 1)
        server.giveItem(Item.of("magma_cream"), 1)
        repeat(3) {
            server.mcPlayer.inventory.add(
                MockSmpItems.potion(Potions.AWKWARD).apply {
                    set(DataComponents.CUSTOM_NAME, Component.literal("Seltsamer Trank"))
                },
            )
        }
        assertTrue(plainFireResistance().canUse(server.agent, HOME), "did not recognize renamed awkward potion")

        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(plainFireResistance()))
        server.runFor(smp, 160)

        assertTrue(server.fireResistances() >= 3, "brewed ${server.fireResistances()} potions")
        assertTrue(smp.done("Brewing") >= 3)

        val mundane = homeServer()
        mundane.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        mundane.giveItem(Items.BLAZE_POWDER, 1)
        mundane.giveItem(Items.NETHER_WART, 1)
        mundane.giveItem(Item.of("magma_cream"), 1)
        mundane.mcPlayer.inventory.add(MockSmpItems.potion(Potions.MUNDANE))
        assertFalse(plainFireResistance().canUse(mundane.agent, HOME), "treated mundane potion as brewable base")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `brews any effect the game has a reagent for, at a stand that is fuelled`() {
        val server = homeServer()
        server.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        server.menus.brewingState().fuelCharges = 20
        server.giveItem(Items.NETHER_WART, 1)
        server.giveItem(Item.of("spider_eye"), 1)
        server.giveItem(Item.of("redstone"), 1)
        server.giveWaterBottles(3)
        val brewing = Brewing(targets = listOf(MobEffect.of("poison")), preferSplash = false)
        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(brewing))
        server.runFor(smp, 160)
        assertEquals(listOf("minecraft:long_poison"), server.carried.mapNotNull { it.potionId }.distinct())
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `plants the wart it harvests again and no other soil`() {
        val server = homeServer()
        server.place(McBlocks.BREWING_STAND, BlockPos(301, 10, 300))
        for (x in 303..305) server.place(McBlocks.SOUL_SAND, BlockPos(x, 9, 300))
        server.world.set(303, 10, 300, RIPE_WART)
        server.giveItem(Item.of("magma_cream"), 1)
        server.giveItem(Items.BLAZE_POWDER, 1)
        server.giveWaterBottles(3)
        val smp = smpOf(server.senses, quickOptions(), Base(HOME), stations = listOf(plainFireResistance()))
        server.runFor(smp, 200)
        assertTrue(server.fireResistances() >= 3, "brewed ${server.fireResistances()} potions")
        val planted = (303..305).filter { x ->
            server.world.getBlockState(BlockPos(x, 10, 300)).`is`(BlockKind.NETHER_WART)
        }
        assertEquals(listOf(303), planted)
    }

    private fun plainFireResistance() = Brewing(
        targets = listOf(MobEffects.FIRE_RESISTANCE),
        preferSplash = false,
        preferExtended = false,
        preferStrong = false,
    )

    private fun isLevelTwo(potion: ItemStack) = potion.potionEffects.orEmpty().any { it.amplifier >= 1 }

    private fun MockSmpServer.giveWaterBottles(count: Int) =
        repeat(count) { mcPlayer.inventory.add(MockSmpItems.potion(Potions.WATER, splash = false)) }

    private fun MockSmpServer.fireResistances() = carried.count { it.isPotionOf(MobEffects.FIRE_RESISTANCE) }

    private fun MockSmpServer.splashPotions(effect: MobEffect) =
        carried.filter { it.`is`(Items.SPLASH_POTION) && it.isPotionOf(effect) }

    private companion object {
        val RIPE_WART by lazy { McBlocks.NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE, 3) }
    }
}
