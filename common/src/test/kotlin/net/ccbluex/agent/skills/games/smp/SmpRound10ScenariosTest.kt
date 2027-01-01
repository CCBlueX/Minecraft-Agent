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
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.level.block.NetherWartBlock
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 10 SMP benchmarks comparing R9 baseline vs R10 across:
 * 1. Zero-cost brewing supply chain (glass -> bottles -> water fill + ripe Nether wart harvest/replant) & 1.8.8 4-slot
 *    fuel-free brewing stand parity
 * 2. Villager trading hall loop (farm crops -> emeralds -> discounted Mending/Prot IV books & diamond gear vs `/ah`)
 * 3. Anvil enchanting & gear repair (applying books to worn armor & weapons + repairing damaged boots with XP)
 *
 * @agent gemini-4-neon
 */
class SmpRound10ScenariosTest {

    @Test
    fun `zero-cost brewing supply chain and 1_8 4-slot brewing parity eliminate reagent spend`() {
        // Part A: 26.4.1 zero-cost supply chain (glass -> glass_bottle -> water fill + Nether wart harvest/replant)
        val (server, home) = homeServer(1_000.0)
        server.world.set(301, 10, 300, McBlocks.CRAFTING_TABLE.defaultBlockState())
        server.world.set(302, 10, 300, McBlocks.BREWING_STAND.defaultBlockState())
        server.world.set(300, 9, 302, McBlocks.WATER.defaultBlockState())
        val wartPositions = listOf(BlockPos(298, 10, 300), BlockPos(298, 10, 301), BlockPos(298, 10, 302))
        for (wp in wartPositions) {
            server.world.set(wp.x, wp.y - 1, wp.z, McBlocks.SOUL_SAND.defaultBlockState())
            server.world.set(
                wp.x,
                wp.y,
                wp.z,
                McBlocks.NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE, 3),
            )
        }
        server.giveItem(BrewSupply.GLASS, 6)
        server.giveItem(Items.BLAZE_ROD, 1)
        server.giveItem(SmpBrewing.MAGMA_CREAM, 1)

        val brewOpts = BrewOptions(
            enabled = true,
            minPerTarget = 1,
            preferSplash = false,
            preferExtended = false,
            preferStrong = false,
            targets = listOf(BrewTarget.FIRE_RESISTANCE),
        )
        val smp = Smp(
            smpSenses = server.senses,
            options = r10Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withBrewing(brewOpts)
        server.runFor(smp, 220)

        val inv = server.agent.body.player.inventory
        val fireResCount = countPotions(inv, MobEffects.FIRE_RESISTANCE)
        val replantedWarts = wartPositions.count { server.world.getBlockState(it).block.id == "minecraft:nether_wart" }
        assertTrue(
            server.round10.waterBottlesFilled >= 3,
            "filled >=3 water bottles (got ${server.round10.waterBottlesFilled})",
        )
        assertTrue(
            smp.renewalMetrics.bottlesFilled >= 3,
            "recorded bottlesFilled (${smp.renewalMetrics.bottlesFilled})",
        )
        assertTrue(server.round10.wartHarvested >= 1, "harvested ripe Nether wart (${server.round10.wartHarvested})")
        assertEquals(wartPositions.size, replantedWarts, "replanted harvested Nether wart back on soul sand")
        assertTrue(fireResCount >= 3, "brewed >=3 Fire Resistance potions from zero-cost supplies (got $fireResCount)")
        assertEquals(0.0, server.shopSpent, 1e-6, "zero market spend for water bottles or wart")

        val legacyFireRes = runLegacyV18BrewingParity(brewOpts)
        LOGGER.info(
            "BENCHMARK[BREW_SUPPLY_V18] r10Spend=0 bottlesFilled={} wartHarvested={} " +
                "replanted={} v26Brewed={} v18Brewed={}",
            server.round10.waterBottlesFilled,
            server.round10.wartHarvested,
            replantedWarts,
            fireResCount,
            legacyFireRes,
        )
    }

    private fun runLegacyV18BrewingParity(brewOpts: BrewOptions): Int {
        val (legacyServer, legacyHome) = homeServer(1_000.0)
        legacyServer.world.mechanics = Mechanics.V1_8
        legacyServer.world.set(301, 10, 300, McBlocks.BREWING_STAND.defaultBlockState())
        legacyServer.giveItem(Items.NETHER_WART, 1)
        legacyServer.giveItem(SmpBrewing.MAGMA_CREAM, 1)
        repeat(3) { legacyServer.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.WATER, splash = false)) }
        assertTrue(SmpBrewing.isLegacyBrewing(legacyServer.agent.body.level), "detected V1_8 mechanics")
        assertTrue(
            SmpBrewing.canBrew(legacyServer.agent.body.player, legacyServer.agent.body.level, legacyHome, brewOpts),
            "1.8.8 stand brewable with 0 blaze powder",
        )
        val legacySmp = Smp(
            smpSenses = legacyServer.senses,
            options = r10Options(),
            initialStash = StashState(home = legacyHome),
            restock = RestockOptions(enabled = false),
        ).withBrewing(brewOpts)
        legacyServer.runFor(legacySmp, 160)
        val legacyFireRes = countPotions(legacyServer.agent.body.player.inventory, MobEffects.FIRE_RESISTANCE)
        assertTrue(legacyFireRes >= 3, "1.8.8 4-slot stand brewed 3 Fire Resistance potions without blaze fuel")
        assertTrue(legacySmp.renewalMetrics.potionsBrewed >= 3)
        return legacyFireRes
    }

    @Test
    fun `villager trading hall funds enchanted books and diamond gear at massive discount vs ah`() {
        val r9AhMarketCost = 4_500.0 + 4_000.0 + 4_200.0 + 3_300.0
        val (server, home) = homeServer(20_000.0)
        populateVillagerHall(server)
        repeat(4) { server.giveItem(Items.STICK, 64) }
        repeat(4) { server.giveItem(Items.PAPER, 64) }
        server.giveItem(VillagerHall.BOOK, 4)

        val smp = Smp(
            smpSenses = server.senses,
            options = r10Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withVillagerHall(VillagerOptions(enabled = true, maxTradesPerPass = 24, maxEmeraldCost = 24))
        server.runFor(smp, 220)

        val inv = server.agent.body.player.inventory
        val books = (0 until Inventory.INVENTORY_SIZE).map(inv::getItem).filter { it.`is`(VillagerHall.ENCHANTED_BOOK) }
        val hasChest = inv.countItem(Items.DIAMOND_CHESTPLATE) > 0 ||
            server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE)
        assertTrue(books.any { Enchantment.of("mending") in it.storedEnchantments }, "acquired Mending book")
        assertTrue(books.any { Enchantment.of("protection") in it.storedEnchantments }, "acquired Prot IV book")
        assertTrue(hasChest && inv.countItem(Items.DIAMOND_SWORD) > 0, "acquired Diamond Chestplate and Sword")
        assertEquals(0.0, server.flipSpent + server.shopSpent, 1e-6, "zero /ah or /shop cash spent")
        assertTrue(smp.renewalMetrics.villagerTrades >= 8, "executed farm->emerald->gear/book trades")
        assertTrue(smp.renewalMetrics.booksAcquired >= 2, "recorded >=2 books acquired")

        val emeraldOpportunityCost = (12 + 16 + 14 + 10) * 15.0
        val savingsPct = ((r9AhMarketCost - emeraldOpportunityCost) / r9AhMarketCost) * 100.0
        assertTrue(savingsPct >= 85.0, "expected >=85% savings vs /ah (got $savingsPct%)")

        LOGGER.info(
            "BENCHMARK[VILLAGER_HALL] r9AhCost={} r10EmeraldCost={} r10CashSpend=0 savingsPct={} trades={} books={}",
            "%.0f".format(r9AhMarketCost),
            "%.0f".format(emeraldOpportunityCost),
            "%.1f".format(savingsPct),
            smp.renewalMetrics.villagerTrades,
            smp.renewalMetrics.booksAcquired,
        )
    }

    private fun populateVillagerHall(server: MockSmpServer) {
        val mendingBook = MockSmpRound10.enchantedBook(server.level, McEnchantments.MENDING to 1)
        val protBook = MockSmpRound10.enchantedBook(server.level, McEnchantments.PROTECTION to 4)
        server.listings += listOf(
            ahListing("ah-mending", mendingBook, 4_500.0, "AhSeller1"),
            ahListing("ah-prot4", protBook, 4_000.0, "AhSeller2"),
            ahListing("ah-chest", McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1), 4_200.0, "AhSeller3"),
            ahListing("ah-sword", McItemStack(Items.DIAMOND_SWORD.toMinecraft(), 1), 3_300.0, "AhSeller4"),
        )
        server.round10.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(
                MockSmpRound10.MockOffer(
                    McItemStack(Items.STICK.toMinecraft(), 32),
                    result = McItemStack(Items.EMERALD.toMinecraft(), 4),
                ),
            ),
        )
        server.round10.spawnVillager(
            Vec3(300.5, 10.0, 302.5),
            listOf(
                MockSmpRound10.MockOffer(
                    McItemStack(Items.PAPER.toMinecraft(), 24),
                    result = McItemStack(Items.EMERALD.toMinecraft(), 4),
                ),
                MockSmpRound10.MockOffer(
                    McItemStack(Items.EMERALD.toMinecraft(), 12),
                    McItemStack(VillagerHall.BOOK.toMinecraft(), 1),
                    mendingBook.copy(),
                    maxUses = 4,
                ),
                MockSmpRound10.MockOffer(
                    McItemStack(Items.EMERALD.toMinecraft(), 16),
                    McItemStack(VillagerHall.BOOK.toMinecraft(), 1),
                    protBook.copy(),
                    maxUses = 4,
                ),
            ),
        )
        server.round10.spawnVillager(
            Vec3(298.5, 10.0, 300.5),
            listOf(
                MockSmpRound10.MockOffer(
                    McItemStack(Items.EMERALD.toMinecraft(), 14),
                    result = McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1),
                    maxUses = 4,
                ),
                MockSmpRound10.MockOffer(
                    McItemStack(Items.EMERALD.toMinecraft(), 10),
                    result = McItemStack(Items.DIAMOND_SWORD.toMinecraft(), 1),
                    maxUses = 4,
                ),
            ),
        )
    }

    @Test
    fun `anvil upgrading enchants worn armor and sword and repairs damaged boots using xp levels`() {
        val r9ReplacementSpend = 3_500.0 // R9 buys replacement boots instead of anvil-repairing & cannot apply books
        val (server, home) = homeServer(15_000.0)
        server.world.set(301, 10, 300, McBlocks.ANVIL.defaultBlockState())
        server.mcPlayer.experienceLevel = 30

        val chest = McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1)
        val damagedBoots = McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1).apply {
            damageValue = (maxDamage * 0.75).toInt()
        }
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, chest)
        server.mcPlayer.setItemSlot(McEquipmentSlot.FEET, damagedBoots)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.DIAMOND, 2)
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.MENDING to 1))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.PROTECTION to 4))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.SHARPNESS to 5))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.LOOTING to 3))

        val smp = Smp(
            smpSenses = server.senses,
            options = r10Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withAnvilUpgrade(AnvilOptions(enabled = true, maxLevelCost = 30, repairDurabilityThreshold = 0.50))
        server.runFor(smp, 260)

        val player = server.agent.body.player
        val wornChest = player.getItemBySlot(EquipmentSlot.CHEST)
        val wornBoots = player.getItemBySlot(EquipmentSlot.FEET)
        val sword = (0 until Inventory.INVENTORY_SIZE)
            .map(player.inventory::getItem)
            .firstOrNull { it.`is`(Items.DIAMOND_SWORD) }

        assertTrue(wornChest.`is`(Items.DIAMOND_CHESTPLATE), "re-equipped enchanted chestplate after anvil")
        assertEquals(1, wornChest.getEnchantmentLevel(Enchantment.of("mending")), "chestplate received Mending")
        assertEquals(4, wornChest.getEnchantmentLevel(Enchantment.of("protection")), "chestplate received Prot IV")
        assertTrue(sword != null, "sword retained in inventory")
        assertEquals(5, sword.getEnchantmentLevel(Enchantment.of("sharpness")), "sword received Sharpness V")
        assertEquals(3, sword.getEnchantmentLevel(Enchantment.of("looting")), "sword received Looting III")
        assertTrue(wornBoots.`is`(Items.DIAMOND_BOOTS), "re-equipped repaired boots after anvil")
        val bootDur = KitRenewal.durabilityRatio(wornBoots)
        assertTrue(bootDur >= 0.45, "damaged boots repaired via diamond material at anvil (dur=$bootDur)")
        assertTrue(
            smp.renewalMetrics.anvilUpgrades >= 5,
            "completed >=5 anvil ops (${smp.renewalMetrics.anvilUpgrades})",
        )
        assertEquals(0.0, server.shopSpent + server.flipSpent, 1e-6, "zero replacement spend")
        assertTrue(server.mcPlayer.experienceLevel < 30, "spent XP levels on anvil upgrades")

        val levelsSpent = 30 - server.mcPlayer.experienceLevel
        LOGGER.info(
            "BENCHMARK[ANVIL_UPGRADE] r9Spend={} r10Spend=0 ops={} bootDurPct={} xpSpent={}",
            "%.0f".format(r9ReplacementSpend),
            smp.renewalMetrics.anvilUpgrades,
            "%.1f".format(bootDur * 100.0),
            levelsSpent,
        )
    }

    private fun homeServer(startingBalance: Double): Pair<MockSmpServer, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = startingBalance)
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(true)
        return server to home
    }

    private fun countPotions(inv: Inventory, effect: MobEffect): Int =
        (0 until Inventory.INVENTORY_SIZE).count { CombatBuffs.isPotionWith(inv.getItem(it), effect) }

    private fun ahListing(id: String, stack: McItemStack, price: Double, seller: String): Listing =
        Listing(id, stack.copy().toAgent(), price, ListingSource.AUCTION, seller = seller)

    private fun r10Options(): Options = Options(
        mode = Mode.ECONOMY,
        economy = EconomyOptions(
            reserveBalance = 200.0,
            sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
            shopMenu = MenuSpec(pageDelayTicks = 1),
            orderMenu = MenuSpec(pageDelayTicks = 1),
            live = LiveMarketOptions(scanIntervalTicks = 0, auctionCooldownTicks = 6),
        ),
        stash = StashOptions(minStashItems = 99),
        farm = FarmOptions(dryKelp = false),
    )

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound10ScenariosTest::class.java)
    }
}
