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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.alchemy.Potions
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.monster.skeleton.Skeleton as McSkeleton
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpShulkerTest {

    @Test
    fun `sells the goods of its shulker boxes while prices are high and keeps the boxes`() {
        val bone = Item.of("bone")
        val gunpowder = Item.of("gunpowder")
        val server = homeServer()
        server.sellQuotes += listOf(SellQuote(bone, 20.0, "mobs"), SellQuote(gunpowder, 24.0, "mobs"))
        server.multipliers["mobs"] = 2.5
        server.buyOrders += BuyOrder("gunpowder", gunpowder, unitPrice = 75.0, remaining = 128, buyer = "Crafter")
        repeat(2) {
            val goods = listOf(mcStack(bone, 64), mcStack(gunpowder, 64))
            server.mcPlayer.inventory.add(MockSmpItems.filledShulker(goods))
        }
        server.giveItem(Items.IRON_PICKAXE, 1)

        val smp = smpOf(server.senses, quickOptions(minStash = 1), StashState(HOME))
        server.runFor(smp, 160)

        assertTrue(smp.done("UnpackingShulker") >= 2, "unpacked both boxes")
        assertEquals(2, server.shulkerBoxes, "lost no box")
        assertTrue(smp.count(Stat.ITEMS_SOLD) >= 256, "sold ${smp.count(Stat.ITEMS_SOLD)}")
        assertTrue(server.totalEarned >= 15_000.0, "earned ${server.totalEarned}")
        assertEquals(0, server.combatTagViolations)
    }

    @Test
    fun `takes a spare kit out of its shulker box instead of buying armor`() {
        val (buying, _) = restoreKit(withShulker = false, ticks = 80)
        val (unpacking, smp) = restoreKit(withShulker = true, ticks = 120)

        assertTrue(buying.shopSpent >= 10_000.0, "without the box it spent ${buying.shopSpent}")
        assertEquals(0.0, unpacking.shopSpent, 1e-6)
        assertTrue(unpacking.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE))
        assertTrue(smp.count(Stat.KIT_RESTORED) >= 6, "restored ${smp.count(Stat.KIT_RESTORED)}")
        assertEquals(1, unpacking.shulkerBoxes, "kept the box")
    }

    @Test
    fun `packs a spare kit into the ender chest and wears it after a death and a restart`(@TempDir dir: File) {
        val server = homeServer(20_000.0)
        giveKitAndSpares(server)
        val kit = EMPTY_KIT.copy(minTotems = 1, minGoldenApples = 4, minEnderPearls = 4, minFireworkRockets = 8)
        val options = quickOptions().copy(kit = kit)
        val file = File(dir, "bot.json")
        val first = smpOf(server.senses, options, StashState(HOME), file = snapshotFile(file))
        server.runFor(first, 120)

        assertEquals(1, first.done("PackingKitShulker"))
        assertTrue(server.enderChest.any { it.toAgent().isFilledShulkerBox }, "put it into the ender chest")
        assertEquals(ShulkerLocation.ENDER_CHEST, first.running.shulkers.kitShulkers().single().location)
        val packed = first.running.shulkers.snapshot()
        first.stop(server.agent)

        loseKit(server)
        val second = smpOf(server.senses, options, file = snapshotFile(file))
        server.runFor(second, 1)
        assertEquals(packed, second.running.shulkers.snapshot(), "still knows the box")
        server.runFor(second, 159)

        assertTrue(second.count(Stat.KIT_RESTORED) >= 1, "took the kit out of the box")
        assertTrue(server.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE))
        assertEquals(1, server.shulkerBoxes)
        assertEquals(0.0, server.spent, 1e-6)
    }

    @Test
    fun `hunts at a spawner and packs its goods, which beats farming crops alone`() {
        val (crops, _) = farm(withSpawner = false)
        val (grinder, smp) = farm(withSpawner = true)

        assertTrue(smp.count(Stat.MOBS_KILLED) >= 2, "killed ${smp.count(Stat.MOBS_KILLED)}")
        assertTrue(smp.count(Stat.SHULKER_ITEMS_PACKED) >= 64, "packed ${smp.count(Stat.SHULKER_ITEMS_PACKED)}")
        assertTrue(grinder.carried.any { it.isFilledShulkerBox }, "carries the box")
        assertTrue(grinder.produced() > crops.produced() * 2.0, "${grinder.produced()} over ${crops.produced()}")
    }

    private fun restoreKit(withShulker: Boolean, ticks: Int): Pair<MockSmpServer, Smp> {
        val server = homeServer(20_000.0)
        server.giveItem(Items.IRON_PICKAXE, 1)
        server.giveItem(Items.BREAD, 16)
        server.listings += listOf(
            shopOffer("helmet", Items.DIAMOND_HELMET, 1, 3_000.0),
            shopOffer("chestplate", Items.DIAMOND_CHESTPLATE, 1, 4_000.0),
            shopOffer("leggings", Items.DIAMOND_LEGGINGS, 1, 3_500.0),
            shopOffer("boots", Items.DIAMOND_BOOTS, 1, 2_500.0),
            shopOffer("totem", Items.TOTEM_OF_UNDYING, 1, 1_500.0),
        )
        if (withShulker) {
            val gear = ARMOR + listOf(Items.TOTEM_OF_UNDYING, Items.TOTEM_OF_UNDYING)
            server.enderChest[0] = MockSmpItems.filledShulker(gear.map { mcStack(it) })
        }
        val kit = EMPTY_KIT.copy(minTotems = 2, minFood = 8)
        val smp = smpOf(server.senses, quickOptions().copy(kit = kit), StashState(HOME))
        server.runFor(smp, ticks)
        return server to smp
    }

    private fun giveKitAndSpares(server: MockSmpServer) {
        server.wear(*ARMOR.toTypedArray())
        server.giveItem(Items.TOTEM_OF_UNDYING, 2)
        server.giveItem(Items.GOLDEN_APPLE, 12)
        server.giveItem(Items.ENDER_PEARL, 8)
        server.giveItem(Items.FIREWORK_ROCKET, 24)
        server.mcPlayer.inventory.add(
            MockSmpVillagers.enchantedGear(
                server.level,
                Items.DIAMOND_CHESTPLATE,
                enchants = arrayOf(McEnchantments.PROTECTION to 4),
            ),
        )
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.giveItem(Item.of("shulker_box"), 1)
        server.giveItem(Items.IRON_PICKAXE, 1)
    }

    private fun loseKit(server: MockSmpServer) {
        McEquipmentSlot.entries.filter { it.isArmor }.forEach { server.mcPlayer.setItemSlot(it, McItemStack.EMPTY) }
        server.mcPlayer.setItemSlot(McEquipmentSlot.OFFHAND, McItemStack.EMPTY)
        for ((slot, stack) in server.carried.withIndex()) {
            if (!stack.`is`(Items.IRON_PICKAXE)) server.mcPlayer.inventory.setItem(slot, McItemStack.EMPTY)
        }
    }

    private fun farm(withSpawner: Boolean): Pair<MockSmpServer, Smp> {
        val server = homeServer(500.0)
        server.multipliers["mobs"] = 2.0
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 8.0, "crops"),
            SellQuote(Item.of("bone"), 90.0, "mobs"),
            SellQuote(Item.of("gunpowder"), 85.0, "mobs"),
        )
        for (x in 296..298) server.place(McBlocks.BAMBOO, BlockPos(x, 10, 302), BlockPos(x, 11, 302))
        server.mcPlayer.inventory.add(
            MockSmpVillagers.enchantedGear(
                server.level,
                Items.DIAMOND_SWORD,
                enchants = arrayOf(McEnchantments.LOOTING to 3),
            ),
        )
        if (withSpawner) buildGrinder(server)
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME))
        server.runFor(smp, 140)
        return server to smp
    }

    private fun buildGrinder(server: MockSmpServer) {
        server.place(McBlocks.SPAWNER, BlockPos(302, 10, 300))
        server.placeChest(BlockPos(298, 10, 300), mcStack(Item.of("bone"), 64), mcStack(Item.of("gunpowder"), 64))
        server.place(McBlocks.HOPPER, BlockPos(298, 11, 300))
        server.giveItem(Item.of("shulker_box"), 1)
        for (spot in listOf(Vec3(302.5, 10.0, 301.5), Vec3(302.0, 10.0, 299.5))) {
            val skeleton = McSkeleton(EntityTypes.SKELETON, server.level)
            skeleton.snapTo(spot.x, spot.y, spot.z, 0f, 0f)
            server.level.add(skeleton)
        }
    }

    private fun MockSmpServer.produced(): Double = totalEarned + carried
        .filter { it.isFilledShulkerBox }
        .sumOf { box -> box.containerItems.sumOf(::itemValue) }

    private companion object {
        val ARMOR =
            listOf(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS)
    }
}
