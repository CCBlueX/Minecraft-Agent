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
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 11 SMP benchmarks comparing R10 baseline vs R11 across:
 * 1. Smithing Table diamond-to-Netherite upgrades & Enchanting Table level-30 lapis bootstrapping (+ 1.8.8 parity)
 * 2. Anvil book-to-book tier merging (Prot III + Prot III -> Prot IV, Sharp IV + Sharp IV -> Sharp V) & per-villager
 *    restock backoff skipping exhausted villagers
 * 3. Schema v4 [ShulkerCatalog] persistence (v1-v3 backward compatible) & automated backup PvP kit-shulker packing into
 *    `/ec` feeding zero-spend [KitRenewal]
 *
 * @agent gemini-4-neon
 */
class SmpRound11ScenariosTest {

    @Test
    fun `smithing netherite upgrades and level-30 table enchanting replace expensive ah gear with 1_8 parity`() {
        val r10AhGearCost = 18_500.0 + 14_000.0 + 9_500.0 // R10 buys Netherite chest+sword & enchanted legs on /ah
        val (server, home) = homeServer(50_000.0)
        server.world.set(301, 10, 300, McBlocks.SMITHING_TABLE.defaultBlockState())
        server.world.set(302, 10, 300, McBlocks.ENCHANTING_TABLE.defaultBlockState())
        server.mcPlayer.experienceLevel = 35

        val protChest = MockSmpRound10.enchantedGear(
            server.level,
            Items.DIAMOND_CHESTPLATE,
            enchants = arrayOf(McEnchantments.PROTECTION to 4),
        )
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, protChest)
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft(), 1))
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE, 3)
        server.giveItem(SmithingUpgrade.NETHERITE_INGOT, 3)
        server.giveItem(EnchantingLoop.LAPIS_LAZULI, 16)

        val smp = Smp(
            smpSenses = server.senses,
            options = r11Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withSmithingUpgrade(SmithingOptions(enabled = true))
            .withEnchantingLoop(EnchantingOptions(enabled = true, minLevel = 15, preferTopRow = true))
        server.runFor(smp, 240)

        val player = server.agent.body.player
        val wornChest = player.getItemBySlot(EquipmentSlot.CHEST)
        val wornLegs = player.getItemBySlot(EquipmentSlot.LEGS)
        val sword = (0 until Inventory.INVENTORY_SIZE)
            .map(player.inventory::getItem)
            .firstOrNull { it.item.id == "minecraft:netherite_sword" }

        assertEquals("minecraft:netherite_chestplate", wornChest.item.id, "chestplate upgraded to Netherite")
        assertEquals(4, wornChest.getEnchantmentLevel(Enchantment.of("protection")), "Netherite kept Prot IV")
        assertEquals("minecraft:netherite_leggings", wornLegs.item.id, "leggings upgraded or enchanted cleanly")
        assertTrue(wornLegs.enchantments.isNotEmpty(), "leggings enchanted at Enchanting Table")
        assertTrue(sword != null && sword.enchantments.isNotEmpty(), "sword enchanted at table and/or upgraded")
        assertTrue(smp.renewalMetrics.smithingUpgrades >= 2, "completed >=2 smithing upgrades")
        assertTrue(smp.renewalMetrics.tableEnchants >= 2, "completed >=2 table enchants")
        assertEquals(0.0, server.shopSpent + server.flipSpent, 1e-6, "zero /ah cash spent")

        val legacyEnchants = verifyV18SmithingAndEnchantingParity()
        LOGGER.info(
            "BENCHMARK[SMITHING_AND_ENCHANT] r10AhCost={} r11Spend=0 savingsPct=100.0 " +
                "smithingOps={} tableEnchants={} v18TableEnchants={}",
            "%.0f".format(r10AhGearCost),
            smp.renewalMetrics.smithingUpgrades,
            smp.renewalMetrics.tableEnchants,
            legacyEnchants,
        )
    }

    private fun verifyV18SmithingAndEnchantingParity(): Int {
        val (legacy, home) = homeServer(1_000.0)
        legacy.world.mechanics = Mechanics.V1_8
        legacy.world.set(301, 10, 300, McBlocks.ENCHANTING_TABLE.defaultBlockState())
        legacy.mcPlayer.experienceLevel = 30
        legacy.giveItem(Items.DIAMOND_SWORD, 1)
        legacy.giveItem(EnchantingLoop.LAPIS_LAZULI, 6)
        assertFalse(SmithingUpgrade.isSupported(legacy.agent.body.level), "1.8.8 cleanly disables SmithingUpgrade")
        val smp = Smp(
            smpSenses = legacy.senses,
            options = r11Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withSmithingUpgrade(SmithingOptions(enabled = true))
            .withEnchantingLoop(EnchantingOptions(enabled = true, minLevel = 1))
        legacy.runFor(smp, 120)
        assertEquals(0, smp.renewalMetrics.smithingUpgrades)
        assertEquals(1, smp.renewalMetrics.tableEnchants, "1.8.8 EnchantingLoop enchanted sword")
        return smp.renewalMetrics.tableEnchants
    }

    @Test
    fun `anvil book tier merging and per-villager restock backoff upgrade tiers and cut wasted opens`() {
        val (server, home) = homeServer(5_000.0)
        seedBookMergeAndRestockScenario(server)
        val smp = Smp(
            smpSenses = server.senses,
            options = r11Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withAnvilUpgrade(AnvilOptions(enabled = true, maxLevelCost = 30))
            .withVillagerHall(
                VillagerOptions(
                    enabled = true,
                    maxTradesPerPass = 1,
                    retryCooldownTicks = 10,
                    restockBackoffTicks = 1_200L,
                ),
            )
        server.runFor(smp, 280)

        val player = server.agent.body.player
        val wornChest = player.getItemBySlot(EquipmentSlot.CHEST)
        val sword = (0 until Inventory.INVENTORY_SIZE)
            .map(player.inventory::getItem)
            .firstOrNull { it.`is`(Items.DIAMOND_SWORD) }

        assertEquals(4, wornChest.getEnchantmentLevel(Enchantment.of("protection")), "merged Prot III+III -> Prot IV")
        assertTrue(sword != null && sword.getEnchantmentLevel(Enchantment.of("sharpness")) == 5, "Sharp IV+IV -> V")
        assertTrue(smp.renewalMetrics.booksMerged >= 2, "merged >=2 book pairs (got ${smp.renewalMetrics.booksMerged})")
        assertTrue(
            smp.renewalMetrics.depletedVillagersSkipped >= 1,
            "skipped depleted villager via backoff (got ${smp.renewalMetrics.depletedVillagersSkipped})",
        )
        assertTrue(
            server.round10.villagerOpens <= 4,
            "bounded opens with backoff (got ${server.round10.villagerOpens})",
        )

        LOGGER.info(
            "BENCHMARK[BOOK_MERGE_AND_RESTOCK] booksMerged={} protLvl={} sharpLvl={} " +
                "depletedSkipped={} totalOpens={}",
            smp.renewalMetrics.booksMerged,
            wornChest.getEnchantmentLevel(Enchantment.of("protection")),
            sword.getEnchantmentLevel(Enchantment.of("sharpness")),
            smp.renewalMetrics.depletedVillagersSkipped,
            server.round10.villagerOpens,
        )
    }

    private fun seedBookMergeAndRestockScenario(server: MockSmpServer) {
        server.world.set(301, 10, 300, McBlocks.ANVIL.defaultBlockState())
        server.mcPlayer.experienceLevel = 30
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1))
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.PROTECTION to 3))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.PROTECTION to 3))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.SHARPNESS to 4))
        server.mcPlayer.inventory.add(MockSmpRound10.enchantedBook(server.level, McEnchantments.SHARPNESS to 4))
        server.giveItem(Items.STICK, 64)
        server.round10.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(
                MockSmpRound10.MockOffer(
                    costA = McItemStack(Items.STICK.toMinecraft(), 16),
                    result = McItemStack(Items.EMERALD.toMinecraft(), 2),
                    maxUses = 1,
                    uses = 1,
                ),
            ),
        )
        server.round10.spawnVillager(
            Vec3(300.5, 10.0, 302.5),
            listOf(
                MockSmpRound10.MockOffer(
                    costA = McItemStack(Items.STICK.toMinecraft(), 16),
                    result = McItemStack(Items.EMERALD.toMinecraft(), 2),
                    maxUses = 2,
                ),
            ),
        )
    }

    @Test
    fun `automated backup pvp kit shulker packs into ec, persists in v4 catalog and funds zero-spend renewal`() {
        val (server, home) = homeServer(20_000.0)
        equipCombatReadySetAndSurplus(server)
        val kitOpts = KitRenewalOptions(
            enabled = true,
            thresholds = KitThresholds(
                minTotems = 1,
                minGoldenApples = 4,
                minEnderPearls = 4,
                minFireworkRockets = 8,
                minObsidian = 0,
                minFood = 0,
            ),
        )
        val smp = Smp(
            smpSenses = server.senses,
            options = r11Options().copy(stash = StashOptions(minStashItems = 99, packShulkers = true)),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
            kitRenewal = kitOpts,
        )
        server.runFor(smp, 120)

        val packed = smp.renewalMetrics.kitShulkersPacked
        assertEquals(1, packed, "packed 1 backup PvP kit shulker")
        assertTrue(
            server.enderChest.any { ShulkerPacker.isFilledShulkerBox(it.toAgent()) },
            "stored kit shulker in /ec",
        )
        assertEquals(1, smp.shulkerCatalog().size, "catalog recorded backup PvP kit shulker")
        assertEquals(ShulkerLocation.ENDER_CHEST, smp.shulkerCatalog().single().location)

        // Verify schema v4 round-trip & backward compatibility with v1, v2 and v3 snapshots
        val decodedV4 = verifyV4SnapshotAndLegacyCompat(smp.snapshot())

        // Now simulate death / kit loss: wipe worn armor + carried consumables -> KitRenewal must unpack from /ec!
        wipeActiveKit(server)
        val freshSmp = Smp(
            smpSenses = server.senses,
            options = r11Options().copy(stash = StashOptions(minStashItems = 99, packShulkers = true)),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
            kitRenewal = kitOpts,
        )
        freshSmp.restore(decodedV4)
        server.runFor(freshSmp, 160)

        assertTrue(freshSmp.renewalMetrics.kitShulkersUnpacked >= 1, "unpacked self-packed backup kit shulker from /ec")
        assertTrue(
            server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE),
            "re-equipped backup chestplate from self-packed shulker",
        )
        assertEquals(0.0, server.shopSpent + server.flipSpent, 1e-6, "zero /ah spend to re-kit after loss")

        LOGGER.info(
            "BENCHMARK[KIT_SHULKER_PACK_V4] packed={} ecStored=true catalogSize={} unpackedAfterLoss={} " +
                "rekitSpend=0 v1v2v3Compat=ok",
            packed,
            decodedV4.shulkerCatalog.size,
            freshSmp.renewalMetrics.kitShulkersUnpacked,
        )
    }

    private fun verifyV4SnapshotAndLegacyCompat(v4Snap: SmpSnapshot): SmpSnapshot {
        assertEquals(4, v4Snap.version)
        val decodedV4 = assertNotNull(SmpSnapshotCodec.decode(SmpSnapshotCodec.encode(v4Snap)))
        assertEquals(v4Snap.shulkerCatalog, decodedV4.shulkerCatalog)
        val decodedV1 = assertNotNull(SmpSnapshotCodec.decode("""{"schemaVersion":1,"savedAtTicks":10}"""))
        val decodedV2 = assertNotNull(SmpSnapshotCodec.decode("""{"schemaVersion":2,"savedAtTicks":20}"""))
        val decodedV3 = assertNotNull(SmpSnapshotCodec.decode("""{"schemaVersion":3,"savedAtTicks":30}"""))
        assertTrue(
            decodedV1.shulkerCatalog.isEmpty() &&
                decodedV2.shulkerCatalog.isEmpty() &&
                decodedV3.shulkerCatalog.isEmpty(),
        )
        return decodedV4
    }

    private fun equipCombatReadySetAndSurplus(server: MockSmpServer) {
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, McItemStack(Items.DIAMOND_HELMET.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.FEET, McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1))
        server.giveItem(Items.TOTEM_OF_UNDYING, 2)
        server.giveItem(Items.GOLDEN_APPLE, 12)
        server.giveItem(Items.ENDER_PEARL, 8)
        server.giveItem(Items.FIREWORK_ROCKET, 24)
        // Surplus backup PvP kit items + empty shulker box
        server.mcPlayer.inventory.add(
            MockSmpRound10.enchantedGear(
                server.level,
                Items.DIAMOND_CHESTPLATE,
                enchants = arrayOf(McEnchantments.PROTECTION to 4),
            ),
        )
        server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.mcPlayer.inventory.add(McItemStack(Item.of("shulker_box").toMinecraft(), 1))
        server.giveItem(Items.IRON_PICKAXE, 1)
    }

    private fun wipeActiveKit(server: MockSmpServer) {
        for (slot in McEquipmentSlot.entries.filter { it.isArmor }) {
            server.mcPlayer.setItemSlot(slot, McItemStack.EMPTY)
        }
        server.mcPlayer.setItemSlot(McEquipmentSlot.OFFHAND, McItemStack.EMPTY)
        for (i in 0 until Inventory.INVENTORY_SIZE) {
            val s = server.mcPlayer.inventory.getItem(i)
            if (!s.isEmpty && s.item != Items.IRON_PICKAXE.toMinecraft()) {
                server.mcPlayer.inventory.setItem(i, McItemStack.EMPTY)
            }
        }
    }

    private fun homeServer(startingBalance: Double): Pair<MockSmpServer, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = startingBalance)
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(true)
        return server to home
    }

    private fun r11Options(): Options = Options(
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
        val LOGGER = LoggerFactory.getLogger(SmpRound11ScenariosTest::class.java)
    }
}
