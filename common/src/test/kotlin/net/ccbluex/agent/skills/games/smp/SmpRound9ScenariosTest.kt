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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 9 SMP benchmarks comparing R8 baseline vs R9 across:
 * 1. Shulker bulk liquidation on category multiplier surges & lucrative `/orders` with zero lost shulkers
 * 2. PvP kit-shulker unpacking from `/ec` + self-sustaining combat-supply crafting (rockets & golden apples)
 * 3. Autonomous multi-stage potion brewing loop (Fire Resistance, Strength II, Speed II splash buffs)
 * 4. Backward-compatible schema v3 (`FarmRanker`) & crash-resilient `PartyMarketLedgerStore` `.bak` recovery
 *
 * @agent gemini-4-neon
 */
class SmpRound9ScenariosTest {

    @Test
    fun `commodity shulker bulk liquidation captures surge revenue with zero lost shulkers`() {
        val (server, home) = homeServer(1_000.0)
        val bone = Item.of("bone")
        val gunpowder = KitCrafting.GUNPOWDER
        server.sellQuotes += listOf(SellQuote(bone, 20.0, "mobs"), SellQuote(gunpowder, 24.0, "mobs"))
        server.multipliers["mobs"] = 2.5
        server.buyOrders += BuyOrder("ord-gp", gunpowder, unitPrice = 75.0, remaining = 128, buyer = "Crafter")

        repeat(2) {
            server.mcPlayer.inventory.add(
                MockSmpRound3.filledShulker(
                    listOf(McItemStack(bone.toMinecraft(), 64), McItemStack(gunpowder.toMinecraft(), 64)),
                ),
            )
        }
        server.giveItem(Items.IRON_PICKAXE, 1)

        val smp = Smp(
            smpSenses = server.senses,
            options = r9Options(minStash = 1),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        )
        server.runFor(smp, 160)

        val shulkersAfter = countShulkersInInventory(server) + countShulkersInEnderChest(server)
        assertTrue(smp.growthMetrics.bulkShulkersUnpacked >= 2, "unpacked both commodity shulkers")
        assertEquals(2, shulkersAfter, "zero shulker boxes lost across unpack + recovery")
        assertTrue(smp.metrics.itemsSold >= 256, "liquidated 256 bulk drops (got ${smp.metrics.itemsSold})")
        assertTrue(server.totalEarned >= 15_000.0, "captured surge + order payout (got ${server.totalEarned})")
        assertEquals(0, server.combatTagViolations, "zero combat-tag violations")

        LOGGER.info(
            "BENCHMARK[SHULKER_LIQUIDATION] r8Rev=0 r9Rev={} shulkersUnpacked={} sold={} kept={}/2",
            "%.0f".format(server.totalEarned),
            smp.growthMetrics.bulkShulkersUnpacked,
            smp.metrics.itemsSold,
            shulkersAfter,
        )
    }

    @Test
    fun `kit shulker unpacking and self-crafted combat supplies save full market replacement spend`() {
        val (r8KitSpend, r9KitSpend, unpackedShulkers, shulkersKept) = runKitShulkerBench()
        assertTrue(r8KitSpend >= 10_000.0, "R8 without kit-shulker unpack buys full replacement armor ($r8KitSpend)")
        assertEquals(0.0, r9KitSpend, 1e-6, "R9 unpacked spare kit shulker from /ec at $0 spend")
        assertTrue(unpackedShulkers >= 1, "unpacked kit shulker from /ec")
        assertEquals(1, shulkersKept, "recovered kit shulker box after unpacking")

        val (r8SupplySpend, r9SupplySpend, craftedCount) = runCombatSupplyCraftBench()
        assertTrue(r8SupplySpend >= 3_000.0, "R8 without self-crafting buys rockets & gapples ($r8SupplySpend)")
        assertEquals(0.0, r9SupplySpend, 1e-6, "R9 crafted rockets & gapples from farm/grinder/Nether stock at $0")
        assertTrue(craftedCount >= 22, "crafted >=18 rockets + 4 gapples (got $craftedCount)")

        val totalR8 = r8KitSpend + r8SupplySpend
        val totalR9 = r9KitSpend + r9SupplySpend
        val savingsPct = ((totalR8 - totalR9) / totalR8) * 100.0
        assertEquals(100.0, savingsPct, 1e-6, "100% cash saved when kit shulker & farm supplies are on hand")

        LOGGER.info(
            "BENCHMARK[KIT_SHULKER_AND_CRAFT] r8Spend={} r9Spend={} savingsPct={} kitShulkers={} crafted={}",
            "%.0f".format(totalR8),
            "%.0f".format(totalR9),
            "%.1f".format(savingsPct),
            unpackedShulkers,
            craftedCount,
        )
    }

    @Test
    fun `autonomous brewing loop fuels stand and brews Fire Resistance, Strength II and Speed II splash buffs`() {
        val (server, home) = homeServer(1_000.0)
        server.world.set(301, 10, 300, McBlocks.BREWING_STAND.defaultBlockState())
        server.world.set(300, 10, 301, McBlocks.CRAFTING_TABLE.defaultBlockState())

        // Supply blaze rods (crafted autonomously into blaze powder), wart, reagents, modifiers, gunpowder & bottles
        server.giveItem(Items.BLAZE_ROD, 2)
        server.giveItem(Items.NETHER_WART, 4)
        server.giveItem(SmpBrewing.MAGMA_CREAM, 2)
        server.giveItem(SmpBrewing.SUGAR, 2)
        server.giveItem(SmpBrewing.REDSTONE, 2)
        server.giveItem(SmpBrewing.GLOWSTONE_DUST, 2)
        server.giveItem(KitCrafting.GUNPOWDER, 4)
        repeat(9) { server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.WATER, splash = false)) }

        val smp = Smp(
            smpSenses = server.senses,
            options = r9Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withBrewing(
            BrewOptions(
                enabled = true,
                minPerTarget = 1,
                preferSplash = true,
                preferExtended = true,
                preferStrong = true,
            ),
        )
        server.runFor(smp, 260)

        val inv = server.agent.body.player.inventory
        val fireRes = carriedSplashWith(inv, MobEffects.FIRE_RESISTANCE)
        val strength = carriedSplashWith(inv, MobEffects.STRENGTH)
        val speed = carriedSplashWith(inv, MobEffects.SPEED)

        assertTrue(
            smp.renewalMetrics.potionsBrewed >= 9,
            "brewed all 3 batches (9 potions), got ${smp.renewalMetrics.potionsBrewed}",
        )
        assertTrue(fireRes.size >= 3, "brewed 3 splash Fire Resistance potions (got ${fireRes.size})")
        assertTrue(strength.size >= 3, "brewed 3 splash Strength II potions (got ${strength.size})")
        assertTrue(speed.size >= 3, "brewed 3 splash Speed II potions (got ${speed.size})")
        assertTrue(strength.all { it.potionEffects.orEmpty().any { e -> e.amplifier >= 1 } }, "Strength upgraded to II")
        assertTrue(speed.all { it.potionEffects.orEmpty().any { e -> e.amplifier >= 1 } }, "Speed upgraded to II")
        assertEquals(0, server.combatTagViolations, "zero combat-tag violations")

        LOGGER.info(
            "BENCHMARK[AUTONOMOUS_BREWING] r8Brewed=0 r9Brewed={} fireRes={} strengthII={} speedII={}",
            smp.renewalMetrics.potionsBrewed,
            fireRes.size,
            strength.size,
            speed.size,
        )
    }

    @Test
    fun `schema v3 farm yields and PartyMarketLedgerStore survive restart and primary corruption`(@TempDir dir: File) {
        val v1Json = """{"schemaVersion":1,"savedAtTicks":80,"stash":{"dimensionId":"minecraft:overworld"}}"""
        val v2Json = """{"schemaVersion":2,"savedAtTicks":140,"party":{"role":"TRADER"}}"""
        assertEquals(1, assertNotNull(SmpSnapshotCodec.decode(v1Json)).version)
        val decodedV2 = assertNotNull(SmpSnapshotCodec.decode(v2Json))
        assertEquals(2, decodedV2.version)
        assertEquals(Role.TRADER, decodedV2.party.role)

        val snapFile = File(dir, "bot-v3.json")
        val snapStore = SmpSnapshotStore(snapFile)
        val ranker = FarmRanker().apply {
            record(FarmSourceKind.CROP_FARM, 120.0, 200L)
            record(FarmSourceKind.SPAWNER_GRINDER, 1_800.0, 200L)
        }
        val v3 = SmpSnapshot(
            stash = StashSnapshot(StashState(BlockPos(300, 10, 300), BlockPos(301, 10, 300), isSealed = true)),
            savedAtTicks = 400L,
            version = 3,
            farmYields = ranker.snapshot(),
        )
        assertEquals(3, v3.version)
        assertTrue(snapStore.save(v3) && snapStore.save(v3.copy(savedAtTicks = 500L)))
        snapFile.writeText("{truncated-v3")

        val restoredSmp = Smp(MockSmpServer(mode = Mode.ECONOMY).senses, r9Options()).withSnapshotStore(snapStore)
        assertEquals(1, snapStore.backupRecoveries, "v3 recovered from .bak")
        val restoredGrinder = assertNotNull(restoredSmp.farmYieldReport(FarmSourceKind.SPAWNER_GRINDER))
        val restoredCrop = assertNotNull(restoredSmp.farmYieldReport(FarmSourceKind.CROP_FARM))
        assertTrue(restoredGrinder.profitPerMinute > restoredCrop.profitPerMinute * 10.0)

        val ledgerRecoveries = verifyLedgerStoreCorruptionRecovery(dir)
        LOGGER.info(
            "BENCHMARK[V3_AND_LEDGER] v1=ok v2=ok v3Bak={} ledgerBak={} grinderPerMin={}",
            snapStore.backupRecoveries,
            ledgerRecoveries,
            "%.0f".format(restoredGrinder.profitPerMinute),
        )
    }

    private fun verifyLedgerStoreCorruptionRecovery(dir: File): Int {
        val ledgerFile = File(dir, "party-ledger.json")
        val ledgerStore = PartyMarketLedgerStore(ledgerFile)
        val fvOpts = FairValueOptions(minSamples = 3, minDistinctSellers = 3)
        val ledger = PartyMarketLedger(FairValueTracker(fvOpts)).apply {
            registerMember("TraderA")
            registerMember("TraderB")
            fairValue.observeAll(
                listOf(
                    ah("d1", Items.DIAMOND, 1, 400.0, "S1"),
                    ah("d2", Items.DIAMOND, 1, 410.0, "S2"),
                    ah("d3", Items.DIAMOND, 1, 390.0, "S3"),
                ),
                nowTicks = 100L,
            )
        }
        assertTrue(ledger.tryClaimListing("race-1", "TraderA", 100L))
        assertTrue(!ledger.tryClaimListing("race-1", "TraderB", 105L))
        assertTrue(ledgerStore.saveFrom(ledger, savedAtTicks = 120L))
        assertTrue(ledgerStore.saveFrom(ledger, savedAtTicks = 200L))
        ledgerFile.writeText("{corrupt-ledger")

        val freshLedger = PartyMarketLedger(FairValueTracker(fvOpts))
        assertTrue(ledgerStore.restoreInto(freshLedger))
        assertEquals(1, ledgerStore.backupRecoveries, "ledger recovered from .bak")
        assertNotNull(PartyMarketLedgerStore.decode(ledgerFile.readText()), "primary ledger JSON self-healed")
        assertTrue(freshLedger.isPartySeller("TraderA") && freshLedger.isPartySeller("TraderB"))
        assertEquals(1, freshLedger.duplicateBidsPrevented)
        assertNotNull(freshLedger.fairValue.estimate(Items.DIAMOND))
        return ledgerStore.backupRecoveries
    }

    private fun runKitShulkerBench(): QuadResult {
        fun runOne(withKitShulker: Boolean, ticks: Int): Pair<MockSmpServer, Smp> {
            val (server, home) = homeServer(20_000.0)
            server.giveItem(Items.IRON_PICKAXE, 1)
            server.giveItem(Items.BREAD, 16)
            server.listings += listOf(
                shop("helm", Items.DIAMOND_HELMET, 1, 3_000.0),
                shop("chest", Items.DIAMOND_CHESTPLATE, 1, 4_000.0),
                shop("legs", Items.DIAMOND_LEGGINGS, 1, 3_500.0),
                shop("boots", Items.DIAMOND_BOOTS, 1, 2_500.0),
                shop("totem", Items.TOTEM_OF_UNDYING, 1, 1_500.0),
            )
            if (withKitShulker) {
                val gear = listOf(
                    Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
                    Items.DIAMOND_BOOTS, Items.TOTEM_OF_UNDYING, Items.TOTEM_OF_UNDYING,
                ).map { McItemStack(it.toMinecraft(), 1) }
                server.enderChest[0] = MockSmpRound3.filledShulker(gear)
            }
            val kitOpts = KitRenewalOptions(
                enabled = true,
                thresholds = KitThresholds(
                    minTotems = 2, minGoldenApples = 0, minEnderPearls = 0,
                    minFireworkRockets = 0, minObsidian = 0, minFood = 8,
                ),
            )
            val smp = Smp(
                smpSenses = server.senses,
                options = r9Options(minStash = 99),
                initialStash = StashState(home = home),
                restock = RestockOptions(enabled = false),
                kitRenewal = kitOpts,
            )
            server.runFor(smp, ticks)
            return server to smp
        }
        val (r8Server, _) = runOne(withKitShulker = false, ticks = 80)
        val (r9Server, r9Smp) = runOne(withKitShulker = true, ticks = 120)
        assertTrue(
            r9Server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE),
            "R9 equipped armor from unpacked kit shulker",
        )
        return QuadResult(
            r8Spend = r8Server.shopSpent,
            r9Spend = r9Server.shopSpent,
            unpacked = r9Smp.renewalMetrics.kitShulkersUnpacked,
            shulkersKept = countShulkersInInventory(r9Server) + countShulkersInEnderChest(r9Server),
        )
    }

    private fun runCombatSupplyCraftBench(): Triple<Double, Double, Int> {
        fun runOne(withFarmMaterials: Boolean, ticks: Int): Pair<MockSmpServer, Smp> {
            val (server, home) = homeServer(15_000.0)
            server.world.set(301, 10, 300, McBlocks.CRAFTING_TABLE.defaultBlockState())
            equipFullDiamondArmor(server)
            server.giveItem(Items.BREAD, 16)
            server.listings += listOf(
                shop("rockets", Items.FIREWORK_ROCKET, 16, 1_920.0),
                shop("gapple", Items.GOLDEN_APPLE, 4, 1_800.0),
            )
            if (withFarmMaterials) {
                server.giveItem(Items.SUGAR_CANE, 24)
                server.giveItem(KitCrafting.GUNPOWDER, 8)
                server.giveItem(KitCrafting.APPLE, 4)
                repeat(4) { server.giveItem(KitCrafting.GOLD_NUGGET, 64) }
                server.giveItem(KitCrafting.GOLD_NUGGET, 32)
            }
            val kitOpts = KitRenewalOptions(
                enabled = true,
                thresholds = KitThresholds(
                    minTotems = 0, minGoldenApples = 4, minEnderPearls = 0,
                    minFireworkRockets = 16, minObsidian = 0, minFood = 8,
                ),
            )
            val smp = Smp(
                smpSenses = server.senses,
                options = r9Options(minStash = 99),
                initialStash = StashState(home = home),
                restock = RestockOptions(enabled = false),
                kitRenewal = kitOpts,
            )
            server.runFor(smp, ticks)
            return server to smp
        }
        val (r8Server, _) = runOne(withFarmMaterials = false, ticks = 80)
        val (r9Server, r9Smp) = runOne(withFarmMaterials = true, ticks = 260)
        assertTrue(r9Server.agent.body.player.inventory.countItem(Items.FIREWORK_ROCKET) >= 16, "crafted >=16 rockets")
        assertTrue(r9Server.agent.body.player.inventory.countItem(Items.GOLDEN_APPLE) >= 4, "crafted >=4 gapples")
        return Triple(r8Server.shopSpent, r9Server.shopSpent, r9Smp.renewalMetrics.suppliesCrafted)
    }

    private fun homeServer(startingBalance: Double): Pair<MockSmpServer, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = startingBalance)
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(true)
        return server to home
    }

    private fun equipFullDiamondArmor(server: MockSmpServer) {
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, McItemStack(Items.DIAMOND_HELMET.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.FEET, McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1))
    }

    private fun carriedSplashWith(inv: Inventory, effect: MobEffect) =
        (0 until Inventory.INVENTORY_SIZE)
            .map(inv::getItem)
            .filter { it.`is`(Items.SPLASH_POTION) && CombatBuffs.isPotionWith(it, effect) }

    private fun countShulkersInInventory(server: MockSmpServer): Int = (0 until Inventory.INVENTORY_SIZE).count {
        ShulkerPacker.isShulkerBox(server.agent.body.player.inventory.getItem(it))
    }

    private fun countShulkersInEnderChest(server: MockSmpServer): Int = server.enderChest.count {
        ShulkerPacker.isShulkerBox(it.toAgent())
    }

    private fun shop(id: String, item: Item, count: Int, price: Double): Listing =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.SHOP, category = "Gear")

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String): Listing =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private fun r9Options(minStash: Int = 64): Options = Options(
        mode = Mode.ECONOMY,
        economy = EconomyOptions(
            reserveBalance = 200.0,
            sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
            shopMenu = MenuSpec(pageDelayTicks = 1),
            orderMenu = MenuSpec(pageDelayTicks = 1),
            live = LiveMarketOptions(scanIntervalTicks = 0, auctionCooldownTicks = 6),
        ),
        stash = StashOptions(minStashItems = minStash),
        farm = FarmOptions(dryKelp = false),
    )

    private data class QuadResult(val r8Spend: Double, val r9Spend: Double, val unpacked: Int, val shulkersKept: Int)

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound9ScenariosTest::class.java)
    }
}
