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
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.durabilityRatio
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class KitRenewalTest {

    @Test
    fun `misses worn out and absent armor and everything it carries too little of`() {
        val server = homeServer()
        server.wear(Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS)
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, damaged(Items.DIAMOND_HELMET, 0.90))

        val missing = KitOptions().missing(server.agent.body.player)

        assertEquals(KitNeed.entries.toSet() - setOf(KitNeed.CHESTPLATE, KitNeed.LEGGINGS), missing.keys)
    }

    @Test
    fun `renews the kit from the ender chest, its chest and then the market at fair prices`() {
        val server = homeServer(5_000.0)
        val chest = BlockPos(301, 10, 300)
        server.placeChest(chest, mcStack(Items.OBSIDIAN, 8), mcStack(Items.BREAD, 16))
        server.menus.listingsPerPage = 8
        server.wear(Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS)
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, damaged(Items.DIAMOND_HELMET, 0.90))
        server.enderChest[0] = mcStack(Items.DIAMOND_HELMET)
        server.enderChest[1] = mcStack(Items.TOTEM_OF_UNDYING)
        server.enderChest[2] = mcStack(Items.TOTEM_OF_UNDYING)
        server.listings += listOf(
            shopOffer("apples", Items.GOLDEN_APPLE, 4, 240.0),
            shopOffer("pearls", Items.ENDER_PEARL, 4, 160.0),
            shopOffer("rockets", Items.FIREWORK_ROCKET, 8, 120.0),
            auction("boots-bait", Items.NETHERITE_BOOTS, 1, 3_900.0, "Scammer"),
            auction("boots-a", Items.DIAMOND_BOOTS, 1, 400.0, "SmithA"),
            auction("boots-b", Items.DIAMOND_BOOTS, 1, 410.0, "SmithB"),
            auction("boots-c", Items.DIAMOND_BOOTS, 1, 390.0, "SmithC"),
            auction("boots-fair", Items.DIAMOND_BOOTS, 1, 320.0, "SmithD"),
        )

        val options = quickOptions(reserve = 1_000.0, minStash = 4).copy(kit = KitOptions())
        val smp = smpOf(server.senses, options, StashState(HOME, chest))
        server.runFor(smp, 120)

        assertEquals(emptyMap(), KitOptions().missing(server.agent.body.player))
        assertTrue(smp.count(Stat.KIT_RESTORED) >= 27, "took ${smp.count(Stat.KIT_RESTORED)} from storage")
        assertTrue(smp.count(Stat.KIT_BOUGHT) >= 17, "bought ${smp.count(Stat.KIT_BOUGHT)}")
        assertTrue(server.balance >= 1_000.0, "kept its reserve, has ${server.balance}")
        assertTrue(server.flipSpent < 1_000.0, "left the bait, spent ${server.flipSpent}")
        assertTrue(server.worn(EquipmentSlot.HEAD).durabilityRatio >= 0.99, "wears the new helmet")
        assertTrue(server.worn(EquipmentSlot.FEET).`is`(Items.DIAMOND_BOOTS))
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `puts on what it carries without moving its hotbar and counts the totem`() {
        val server = homeServer()
        repeat(9) { server.mcPlayer.inventory.setItem(it, mcStack(Items.COBBLESTONE, it + 1)) }
        server.mcPlayer.inventory.setItem(20, mcStack(Items.DIAMOND_HELMET))
        server.mcPlayer.inventory.setItem(21, mcStack(Items.TOTEM_OF_UNDYING))
        val smp = smpOf(server.senses, quickOptions().copy(kit = KitOptions()))
        server.runFor(smp, 10)

        assertEquals(Items.DIAMOND_HELMET, server.worn(EquipmentSlot.HEAD).item)
        assertEquals((1..9).toList(), (0..8).map { server.mcPlayer.inventory.getItem(it).count })
        assertTrue(server.holdsTotem())
        assertEquals(1, smp.count(Stat.TOTEMS_RESTOCKED))
    }

    @Test
    fun `leaves an overpriced auction although it needs the item`() {
        val server = homeServer(10_000.0)
        val session = Session(server.agent, server.senses, SmpConfig(quickOptions(reserve = 500.0)))
        session.trader.fairValue.observe(
            listOf(
                auction("totem-a", Items.TOTEM_OF_UNDYING, 1, 500.0, "SellerA"),
                auction("totem-b", Items.TOTEM_OF_UNDYING, 1, 520.0, "SellerB"),
                auction("totem-c", Items.TOTEM_OF_UNDYING, 1, 490.0, "SellerC"),
            ),
        )
        val totem = ItemMatch.of(Items.TOTEM_OF_UNDYING)

        server.listings += auction("totem-bait", Items.TOTEM_OF_UNDYING, 1, 2_500.0, "Scammer")
        assertNull(session.kitOffer(KitOptions(), totem))

        server.listings += auction("totem-fair", Items.TOTEM_OF_UNDYING, 1, 480.0, "SellerD")
        assertEquals("totem-fair", session.kitOffer(KitOptions(), totem)?.id)
    }

    @Test
    fun `gets away from a player while its kit is incomplete`() {
        val server = homeServer(home = BlockPos(260, 10, 260))
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.giveItem(Items.NETHERITE_SWORD, 1)
        server.giveItem(Items.ENDER_PEARL, 1)
        val rival = server.level.playerNamed("RivalFighter", Vec3(305.5, 10.0, 300.5))
        rival.setItemSlot(McEquipmentSlot.MAINHAND, mcStack(Items.IRON_SWORD))
        server.opponents += "RivalFighter"
        val options = quickOptions().copy(kit = KitOptions())

        val session = Session(server.agent, server.senses, SmpConfig(options))
        val decision = assertIs<CombatDecision.Flee>(session.defense.combat.assess())
        assertEquals(FleeReason.UNDER_KITTED, decision.reason)

        val smp = smpOf(server.senses, options)
        server.runFor(smp, 5)
        assertTrue(smp.count(Stat.UNDER_KITTED_FLEES) >= 1)
        assertTrue(server.pearlsThrown >= 1, "threw a pearl")
        assertTrue(server.combat.attackWeaponsLog.isEmpty(), "never hit the player")
    }

    @Test
    fun `mends its armor with bottles instead of buying new armor`() {
        val (buying, _) = repairArmor(mendsWithBottles = false)
        val (mending, smp) = repairArmor(mendsWithBottles = true)

        assertTrue(buying.shopSpent >= 7_500.0, "without bottles it spent ${buying.shopSpent}")
        assertTrue(smp.count(Stat.XP_BOTTLES_THROWN) >= 10, "threw ${smp.count(Stat.XP_BOTTLES_THROWN)}")
        assertTrue(mending.shopSpent <= 600.0, "spent ${mending.shopSpent}")
        for (slot in listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST)) {
            val armor = mending.worn(slot)
            assertTrue(armor.durabilityRatio >= 0.85, "$slot is at ${armor.durabilityRatio}")
            assertTrue(armor.hasMending, "kept its own armor")
        }
    }

    @Test
    fun `wears the chestplate to fight and the elytra over the void`() {
        val server = homeServer(env = endIsland("SwapBot"), home = END_HOME)
        server.dimensionId = Level.END
        server.combat.simulateVoidDeath = true
        server.mcPlayer.snapTo(298.5, 10.0, 298.5, 0f, 0f)
        server.wear(Items.ELYTRA)
        server.giveItem(Items.DIAMOND_CHESTPLATE, 1)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.FIREWORK_ROCKET, 4)
        val smp = smpOf(server.senses, quickOptions(), StashState(END_HOME, dimensionId = Level.END))

        val raider = server.level.playerNamed("EndRaider", Vec3(301.0, 10.0, 298.5))
        server.opponents += "EndRaider"
        server.runFor(smp, 8)
        assertTrue(server.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE), "dressed for the fight")
        assertTrue(server.carried(Items.ELYTRA) >= 1, "still has the elytra")

        raider.discard()
        server.runFor(smp, 4)
        server.fallOffIsland()
        server.runFor(smp, 30)
        assertEquals(0, server.combat.voidDeaths)
        assertTrue(smp.count(Stat.VOID_RESCUES) >= 1)
        assertTrue(server.worn(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE), "changed back after landing")
        assertTrue(server.carried(Items.ELYTRA) >= 1, "still has the elytra after landing")
        assertTrue(smp.count(Stat.CHEST_SWAPS) >= 2)
    }

    @Test
    fun `crafts rockets and golden apples from its stock instead of buying them`() {
        val (buying, _) = fillSupplies(withMaterials = false, ticks = 80)
        val (crafting, smp) = fillSupplies(withMaterials = true, ticks = 260)

        assertTrue(buying.shopSpent >= 3_000.0, "without materials it spent ${buying.shopSpent}")
        assertEquals(0.0, crafting.shopSpent, 1e-6)
        assertTrue(crafting.carried(Items.FIREWORK_ROCKET) >= 16)
        assertTrue(crafting.carried(Items.GOLDEN_APPLE) >= 4)
        assertTrue(smp.count(Stat.KIT_CRAFTED) >= 22, "crafted ${smp.count(Stat.KIT_CRAFTED)}")
    }

    private fun repairArmor(mendsWithBottles: Boolean): Pair<MockSmpServer, Smp> {
        val server = homeServer(12_000.0)
        server.wear(Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS)
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, mendable(server, Items.DIAMOND_HELMET, damage = 300))
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, mendable(server, Items.DIAMOND_CHESTPLATE, damage = 440))
        server.listings += listOf(
            shopOffer("bottles", Items.EXPERIENCE_BOTTLE, 16, 120.0),
            shopOffer("helmet", Items.DIAMOND_HELMET, 1, 4_000.0),
            shopOffer("chestplate", Items.DIAMOND_CHESTPLATE, 1, 4_000.0),
        )
        val options = quickOptions(reserve = 500.0).copy(kit = EMPTY_KIT.copy(mendWithXpBottles = mendsWithBottles))
        val smp = smpOf(server.senses, options, StashState(HOME))
        server.runFor(smp, 240)
        return server to smp
    }

    private fun fillSupplies(withMaterials: Boolean, ticks: Int): Pair<MockSmpServer, Smp> {
        val server = homeServer(15_000.0)
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(301, 10, 300))
        server.wear(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS)
        server.giveItem(Items.BREAD, 16)
        server.listings += listOf(
            shopOffer("rockets", Items.FIREWORK_ROCKET, 16, 1_920.0),
            shopOffer("apples", Items.GOLDEN_APPLE, 4, 1_800.0),
        )
        if (withMaterials) {
            server.giveItem(Items.SUGAR_CANE, 24)
            server.giveItem(Items.GUNPOWDER, 8)
            server.giveItem(Item.of("apple"), 4)
            repeat(4) { server.giveItem(Items.GOLD_NUGGET, 64) }
            server.giveItem(Items.GOLD_NUGGET, 32)
        }
        val kit = EMPTY_KIT.copy(minGoldenApples = 4, minFireworkRockets = 16, minFood = 8)
        val smp = smpOf(server.senses, quickOptions().copy(kit = kit), StashState(HOME))
        server.runFor(smp, ticks)
        return server to smp
    }

    private fun mendable(server: MockSmpServer, item: Item, damage: Int): McItemStack = MockSmpVillagers
        .enchantedGear(server.level, item, damage, McEnchantments.MENDING to 1)

    private fun damaged(item: Item, share: Double): McItemStack =
        mcStack(item).apply { damageValue = (maxDamage * share).toInt() }
}
