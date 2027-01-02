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

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockSmpServer
import net.ccbluex.agent.skills.games.smp.MockSmpVillagers
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.place
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.skills.games.smp.spent
import net.ccbluex.agent.skills.games.smp.wear
import net.ccbluex.agent.skills.games.smp.worn
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.item.durabilityRatio
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class AnvilTest {

    @Test
    fun `puts books on worn armor and the sword and repairs the boots`() {
        val server = homeServer(15_000.0)
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 30
        server.wear(Items.DIAMOND_CHESTPLATE)
        val boots = McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1).apply { damageValue = (maxDamage * 0.75).toInt() }
        server.mcPlayer.setItemSlot(McEquipmentSlot.FEET, boots)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.DIAMOND, 2)
        server.giveBook(McEnchantments.MENDING, 1)
        server.giveBook(McEnchantments.PROTECTION, 4)
        server.giveBook(McEnchantments.SHARPNESS, 5)
        server.giveBook(McEnchantments.LOOTING, 3)

        val anvil = Anvil(maxLevelCost = 30, repairDurabilityThreshold = 0.50)
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(anvil))
        server.runFor(smp, 260)

        val chestplate = server.worn(EquipmentSlot.CHEST)
        val repaired = server.worn(EquipmentSlot.FEET)
        val sword = server.carried.single { it.`is`(Items.DIAMOND_SWORD) }
        assertTrue(chestplate.`is`(Items.DIAMOND_CHESTPLATE), "wears the chestplate again")
        assertEquals(1, chestplate.levelOf("mending"))
        assertEquals(4, chestplate.levelOf("protection"))
        assertEquals(5, sword.levelOf("sharpness"))
        assertEquals(3, sword.levelOf("looting"))
        assertTrue(repaired.`is`(Items.DIAMOND_BOOTS), "wears the boots again")
        assertTrue(repaired.durabilityRatio >= 0.45, "boots are at ${repaired.durabilityRatio}")
        assertTrue(smp.done("Anvil") >= 5, "used the anvil ${smp.done("Anvil")} times")
        assertEquals(0.0, server.spent, 1e-6)
        assertTrue(server.mcPlayer.experienceLevel < 30, "paid with levels")
    }

    @Test
    fun `merges two equal books before it uses them`() {
        val server = homeServer(5_000.0)
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 30
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        repeat(2) { server.giveBook(McEnchantments.PROTECTION, 3) }
        repeat(2) { server.giveBook(McEnchantments.SHARPNESS, 4) }

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(Anvil(maxLevelCost = 30)))
        server.runFor(smp, 280)

        val sword = server.carried.single { it.`is`(Items.DIAMOND_SWORD) }
        assertEquals(4, server.worn(EquipmentSlot.CHEST).levelOf("protection"), "merged III and III")
        assertEquals(5, sword.levelOf("sharpness"), "merged IV and IV")
        assertEquals(4, smp.done("Anvil"), "merged two pairs and used both results")
        assertTrue(server.carried.none { it.`is`(Items.ENCHANTED_BOOK) }, "used every book")
    }

    @Test
    fun `leaves a job it cannot pay until it has the levels`() {
        val server = homeServer(5_000.0)
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 1
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveBook(McEnchantments.PROTECTION, 4)

        val anvil = Anvil()
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(anvil))
        server.runFor(smp, 120)
        assertEquals(0, smp.done("Anvil"))
        assertFalse(anvil.canUse(server.agent, HOME), "tries again without the levels")
        assertTrue(server.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE), "wears its chestplate again")

        server.mcPlayer.experienceLevel = 30
        server.runFor(smp, 120)
        assertEquals(4, server.worn(EquipmentSlot.CHEST).levelOf("protection"))
    }

    @Test
    fun `puts worn armor back on when the station job is cancelled`() {
        val server = homeServer()
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 30
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveBook(McEnchantments.PROTECTION, 4)

        val scope = TickScope()
        val job = scope.launch { Anvil().use(server.agent, HOME) { false } }
        var tookOff = false
        for (tick in 0 until 30) {
            server.tick()
            scope.tick()
            if (server.worn(EquipmentSlot.CHEST).isEmpty) {
                tookOff = true
                job.cancel()
                scope.tick()
                break
            }
        }

        assertTrue(tookOff, "never took the chestplate off")
        assertTrue(
            server.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE),
            "left the chestplate off after cancel",
        )
    }

    /** @agent gemini-4-neon */
    @Test
    fun `prefers raw material and never sacrifices an enchanted twin`() {
        val server = homeServer()
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 30
        val main = server.enchanted(Items.DIAMOND_PICKAXE, McEnchantments.EFFICIENCY to 5)
            .apply { damageValue = (maxDamage * 0.75).toInt() }
        server.mcPlayer.inventory.add(main)
        server.mcPlayer.inventory.add(server.enchanted(Items.DIAMOND_PICKAXE, McEnchantments.SILK_TOUCH to 1))
        server.giveItem(Items.DIAMOND, 2)

        val anvil = Anvil(repairDurabilityThreshold = 0.55)
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(anvil))
        server.runFor(smp, 120)

        val repaired = server.carried.single { it.`is`(Items.DIAMOND_PICKAXE) && it.levelOf("efficiency") == 5 }
        assertTrue(repaired.durabilityRatio >= 0.55, "did not repair main pickaxe: ${repaired.durabilityRatio}")
        assertTrue(
            server.carried.any { it.`is`(Items.DIAMOND_PICKAXE) && it.levelOf("silk_touch") == 1 },
            "sacrificed the enchanted spare pickaxe",
        )
        assertTrue(server.carried.sumOf { if (it.`is`(Items.DIAMOND)) it.count else 0 } < 2, "did not use diamonds")

        val noDiamonds = homeServer()
        noDiamonds.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        noDiamonds.mcPlayer.experienceLevel = 30
        val damaged = McItemStack(Items.DIAMOND_PICKAXE.toMinecraft(), 1).apply {
            damageValue = (maxDamage * 0.75).toInt()
        }
        noDiamonds.mcPlayer.inventory.add(damaged)
        noDiamonds.mcPlayer.inventory.add(
            noDiamonds.enchanted(Items.DIAMOND_PICKAXE, McEnchantments.SILK_TOUCH to 1),
        )
        assertFalse(Anvil().canUse(noDiamonds.agent, HOME), "offered to sacrifice enchanted twin without material")

        noDiamonds.giveItem(Items.DIAMOND_PICKAXE, 1)
        assertTrue(Anvil().canUse(noDiamonds.agent, HOME), "refused an unenchanted twin when out of material")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `skips mutually exclusive enchantments instead of retrying them`() {
        val server = homeServer()
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 10
        server.mcPlayer.setItemSlot(
            McEquipmentSlot.CHEST,
            server.enchanted(Items.DIAMOND_CHESTPLATE, McEnchantments.PROTECTION to 4),
        )
        server.giveBook(McEnchantments.FIRE_PROTECTION, 4)

        val anvil = Anvil()
        assertFalse(anvil.canUse(server.agent, HOME), "planned fire protection on protection armor")

        val swordServer = homeServer()
        swordServer.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        swordServer.mcPlayer.experienceLevel = 10
        swordServer.mcPlayer.inventory.add(swordServer.enchanted(Items.DIAMOND_SWORD, McEnchantments.SHARPNESS to 5))
        swordServer.giveBook(McEnchantments.SMITE, 5)
        val swordAnvil = Anvil()
        val smp = smpOf(swordServer.senses, quickOptions(), StashState(HOME), stations = listOf(swordAnvil))
        swordServer.runFor(smp, 60)
        swordServer.mcPlayer.experienceLevel = 15
        assertFalse(swordAnvil.canUse(swordServer.agent, HOME), "retried incompatible sharpness and smite")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `puts books on all gear the game lets it, as high as the game goes`() {
        val server = homeServer()
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 60
        server.mcPlayer.inventory.add(McItemStack(Item.of("trident").toMinecraft(), 1))
        repeat(2) { server.giveBook(McEnchantments.IMPALING, 4) }

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(Anvil()))
        server.runFor(smp, 160)
        assertEquals(5, server.carried.single { it.`is`(Item.of("trident")) }.levelOf("impaling"))
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `takes what excludes each other from the game`() {
        fun canAdd(gear: String, present: ResourceKey<McEnchantment>, book: ResourceKey<McEnchantment>): Boolean {
            val server = homeServer()
            server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
            server.mcPlayer.experienceLevel = 30
            server.mcPlayer.inventory.add(server.enchanted(Item.of(gear), present to 1))
            server.giveBook(book, 1)
            return Anvil().canUse(server.agent, HOME)
        }
        assertTrue(canAdd("trident", McEnchantments.LOYALTY, McEnchantments.CHANNELING))
        assertFalse(canAdd("trident", McEnchantments.LOYALTY, McEnchantments.RIPTIDE))
        assertFalse(canAdd("trident", McEnchantments.RIPTIDE, McEnchantments.CHANNELING))
        assertTrue(canAdd("crossbow", McEnchantments.MULTISHOT, McEnchantments.QUICK_CHARGE))
        assertFalse(canAdd("crossbow", McEnchantments.MULTISHOT, McEnchantments.PIERCING))
        assertFalse(canAdd("trident", McEnchantments.LOYALTY, McEnchantments.VANISHING_CURSE), "cursed its own gear")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `repairs a worn elytra with what the game repairs it with and wears it again`() {
        val server = homeServer()
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.mcPlayer.experienceLevel = 30
        server.mcPlayer.setItemSlot(
            McEquipmentSlot.CHEST,
            McItemStack(Items.ELYTRA.toMinecraft(), 1).apply { damageValue = maxDamage - 10 },
        )
        server.giveItem(Item.of("phantom_membrane"), 1)

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(Anvil()))
        server.runFor(smp, 60)
        val worn = server.worn(EquipmentSlot.CHEST)
        assertTrue(worn.`is`(Items.ELYTRA), "wears $worn")
        assertTrue(worn.durabilityRatio > 0.2, "left at ${worn.durabilityRatio}")
    }

    private fun MockSmpServer.enchanted(
        item: Item,
        vararg enchantments: Pair<ResourceKey<McEnchantment>, Int>,
    ): McItemStack = McItemStack(item.toMinecraft(), 1).apply {
        val lookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        for ((key, level) in enchantments) enchant(lookup.getOrThrow(key), level)
    }

    private fun MockSmpServer.giveBook(enchantment: ResourceKey<McEnchantment>, level: Int) {
        mcPlayer.inventory.add(MockSmpVillagers.enchantedBook(this.level, enchantment to level))
    }

    private fun ItemStack.levelOf(enchantment: String) = getEnchantmentLevel(Enchantment.of(enchantment))
}
