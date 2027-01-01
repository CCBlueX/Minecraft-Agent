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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Unit and integration tests for [KitRenewal]: combat-readiness threshold auditing (armor durability, totems, golden
 * apples, ender pearls, rockets, obsidian, food), storage-first restock (`/ec` -> vault -> `/shop` or fair-value
 * `/ah`), spoof-listing rejection and under-kitted PvP avoidance.
 *
 * @agent gemini-4-neon
 */
class KitRenewalTest {

    @Test
    fun `detects damaged armor and every combat-consumable threshold deficit`() {
        val server = MockSmpServer(mode = Mode.ECONOMY)
        val damagedHelmet = McItemStack(Items.DIAMOND_HELMET.toMinecraft()).apply {
            damageValue = (maxDamage * 0.90).toInt()
        }
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, damagedHelmet)
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft()))
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft()))
        // Boots intentionally missing

        val readiness = KitRenewal.assess(server.agent.body.player, KitRenewalOptions())
        assertFalse(readiness.isCombatReady)
        assertTrue(EquipmentSlot.HEAD in readiness.damagedArmorSlots, "damaged helmet flagged")
        assertTrue(EquipmentSlot.FEET in readiness.damagedArmorSlots, "missing boots flagged")
        val kinds = readiness.deficits.map { it.kind }.toSet()
        assertTrue(KitNeedKind.HELMET in kinds)
        assertTrue(KitNeedKind.BOOTS in kinds)
        assertTrue(KitNeedKind.TOTEMS in kinds)
        assertTrue(KitNeedKind.GOLDEN_APPLES in kinds)
        assertTrue(KitNeedKind.ENDER_PEARLS in kinds)
        assertTrue(KitNeedKind.FIREWORK_ROCKETS in kinds)
        assertTrue(KitNeedKind.OBSIDIAN in kinds)
        assertTrue(KitNeedKind.FOOD in kinds)
    }

    @Test
    fun `renews full combat kit from ender chest first, vault chest second, and fair-value market third`() {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 5_000.0)
        val home = BlockPos(300, 10, 300)
        val vaultChest = BlockPos(301, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(vaultChest.x, vaultChest.y, vaultChest.z, McBlocks.CHEST.defaultBlockState())
        server.menus.listingsPerPage = 8

        // Start with damaged helmet, healthy chestplate/leggings, missing boots, zero consumables
        val damagedHelmet = McItemStack(Items.DIAMOND_HELMET.toMinecraft()).apply {
            damageValue = (maxDamage * 0.90).toInt()
        }
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, damagedHelmet)
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft()))
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft()))

        // /ec supplies fresh helmet + 2 totems
        server.enderChest[0] = McItemStack(Items.DIAMOND_HELMET.toMinecraft(), 1)
        server.enderChest[1] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
        server.enderChest[2] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)

        // Vault chest supplies 8 obsidian + 16 bread
        val vaultSlots = Array(27) { McItemStack.EMPTY }
        vaultSlots[0] = McItemStack(Items.OBSIDIAN.toMinecraft(), 8)
        vaultSlots[1] = McItemStack(Items.BREAD.toMinecraft(), 16)
        server.chests[vaultChest] = vaultSlots

        // Market has /shop for gapples, pearls, rockets + fair-value /ah boots + overpriced spoofed /ah boots!
        server.listings += listOf(
            Listing("shop-gapples", TestInventories.stack(Items.GOLDEN_APPLE, 4), 240.0, ListingSource.SHOP),
            Listing("shop-pearls", TestInventories.stack(Items.ENDER_PEARL, 4), 160.0, ListingSource.SHOP),
            Listing("shop-rockets", TestInventories.stack(Items.FIREWORK_ROCKET, 8), 120.0, ListingSource.SHOP),
            ah("ah-boots-spoof", Items.NETHERITE_BOOTS, 1, 3_900.0, "Scammer"),
            ah("ah-boots-a", Items.DIAMOND_BOOTS, 1, 400.0, "SmithA"),
            ah("ah-boots-b", Items.DIAMOND_BOOTS, 1, 410.0, "SmithB"),
            ah("ah-boots-c", Items.DIAMOND_BOOTS, 1, 390.0, "SmithC"),
            ah("ah-boots-fair", Items.DIAMOND_BOOTS, 1, 320.0, "SmithD"),
        )

        val kitOpts = KitRenewalOptions(enabled = true, maxAuctionOverpayRatio = 1.25)
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                economy = EconomyOptions(
                    reserveBalance = 1_000.0,
                    shopMenu = MenuSpec(pageDelayTicks = 1),
                    live = LiveMarketOptions(scanIntervalTicks = 0),
                ),
                farm = FarmOptions(dryKelp = false),
            ),
            initialStash = StashState(home = home, chest = vaultChest, isSealed = false),
            restock = RestockOptions(enabled = false),
            kitRenewal = kitOpts,
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))

        server.runFor(smp, 120)

        val after = KitRenewal.assess(server.agent.body.player, kitOpts)
        assertTrue(after.isCombatReady, "full combat kit restored, deficits=${after.deficits}")
        assertTrue(smp.renewalMetrics.kitRestoredFromStorage >= 27, "pulled helmet, totems, obsidian & food")
        assertTrue(smp.renewalMetrics.kitItemsBought >= 17, "bought gapples, pearls, rockets & boots")
        assertTrue(server.balance >= 1_000.0, "respected budget reserve (bal=${server.balance})")
        assertTrue(server.flipSpent < 1_000.0, "rejected $3,900 spoofed boots, spent=${server.flipSpent}")
        val wornHelmet = server.agent.body.player.getItemBySlot(EquipmentSlot.HEAD)
        assertTrue(KitRenewal.durabilityRatio(wornHelmet) >= 0.99, "replaced damaged helmet with fresh /ec helmet")
        val wornBoots = server.agent.body.player.getItemBySlot(EquipmentSlot.FEET)
        assertTrue(wornBoots.`is`(Items.DIAMOND_BOOTS), "equipped purchased boots")
    }

    @Test
    fun `rejects overpriced auction purchase when fair value is established`() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val listings = listOf(
            ah("t-1", Items.TOTEM_OF_UNDYING, 1, 500.0, "A"),
            ah("t-2", Items.TOTEM_OF_UNDYING, 1, 520.0, "B"),
            ah("t-3", Items.TOTEM_OF_UNDYING, 1, 490.0, "C"),
        )
        tracker.observeAll(listings)
        val spoofOnly = object : Economy {
            override val balance: Double = 10_000.0
            override val listings: List<Listing> = listOf(
                ah("t-bait", Items.TOTEM_OF_UNDYING, 1, 2_500.0, "Scam"),
            )
        }
        val buy = KitRenewal.selectMarketPurchase(
            deficit = KitDeficit(KitNeedKind.TOTEMS, 1, "low totems"),
            economy = spoofOnly,
            fairValue = tracker,
            reserveBalance = 500.0,
            maxAuctionOverpayRatio = 1.25,
        )
        assertEquals(null, buy, "rejected $2,500 spoof totem when fair value is ~$500")
    }

    @Test
    fun `avoids entering PvP engagements while under-kitted and flees safely`() {
        val server = MockSmpServer(mode = Mode.ECONOMY)
        server.serverHome = BlockPos(260, 10, 260)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        // Carries a sword that would normally beat an iron enemy, but missing armor & totems!
        server.giveItem(Items.NETHERITE_SWORD, 1)
        server.giveItem(Items.ENDER_PEARL, 1)
        val rival = server.level.playerNamed("RivalFighter", Vec3(305.5, 10.0, 300.5))
        rival.setItemSlot(McEquipmentSlot.MAINHAND, McItemStack(Items.IRON_SWORD.toMinecraft()))
        server.opponents += "RivalFighter"

        val decision = Combat.assess(
            agent = server.agent,
            senses = server.senses,
            options = Options(),
            attacker = null,
            underKitted = true,
        )
        val flee = assertIs<CombatDecision.Flee>(decision)
        assertEquals("under-kitted", flee.reason)

        val smp = Smp(
            smpSenses = server.senses,
            restock = RestockOptions(enabled = false),
            kitRenewal = KitRenewalOptions(enabled = true, avoidPvpWhenUnderKitted = true),
        )
        server.runFor(smp, 5)
        assertTrue(smp.renewalMetrics.underKittedFlees >= 1, "recorded under-kitted disengagement")
        assertTrue(server.pearlsThrown >= 1, "used spacing pearl instead of engaging under-kitted")
        assertTrue(server.round4.attackWeaponsLog.isEmpty(), "never swung at enemy while under-kitted")
    }

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String): Listing =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)
}
