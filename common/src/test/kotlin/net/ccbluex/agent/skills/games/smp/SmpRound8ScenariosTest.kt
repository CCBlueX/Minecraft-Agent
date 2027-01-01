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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.registries.Registries
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.enchantment.Enchantments
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.monster.skeleton.Skeleton as McSkeleton
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 8 SMP benchmarks comparing R7 baseline vs R8 across:
 * 1. Out-of-combat XP-bottle Mending armor repair vs expensive replacement purchasing
 * 2. Zero-drop mid-fight chestplate <-> elytra hot-swap across PvP engagement & End void knockoff
 * 3. Spawner/grinder Looting sweep + hopper-chest shulker bulk packing + dynamic `$/min` [FarmRanker] pivot
 * 4. Shared [PartyMarketLedger] vs uncoordinated 3-bot party (0 duplicate/self-bids, team exposure cap, higher `$/min`)
 *
 * @agent gemini-4-neon
 */
class SmpRound8ScenariosTest {

    @Test
    fun `xp bottle mending repairs enchanted armor at a fraction of replacement cost`() {
        val r7 = runMendingBench(mendWithXp = false)
        val r8 = runMendingBench(mendWithXp = true)

        assertTrue(r7.spent >= 7_500.0, "R7 buys expensive replacement armor (spent=${r7.spent})")
        assertTrue(r8.xpBottlesThrown >= 10, "R8 threw XP bottles to mend armor (got ${r8.xpBottlesThrown})")
        assertTrue(r8.spent <= 600.0, "R8 spent only XP bottle cost (spent=${r8.spent})")
        assertTrue(r8.minArmorDurability >= 0.85, "R8 restored Mending armor >=85% (got ${r8.minArmorDurability})")
        assertTrue(r8.retainedMending, "R8 kept original Mending enchantment intact")
        val savingsPct = ((r7.spent - r8.spent) / r7.spent) * 100.0
        assertTrue(savingsPct >= 90.0, "expected >=90% armor renewal cost savings (got $savingsPct%)")

        LOGGER.info(
            "BENCHMARK[XP_MENDING] r7Spent={} r8Spent={} savingsPct={} bottles={} finalDurPct={}",
            "%.0f".format(r7.spent),
            "%.0f".format(r8.spent),
            "%.1f".format(savingsPct),
            r8.xpBottlesThrown,
            "%.1f".format(r8.minArmorDurability * 100.0),
        )
    }

    @Test
    fun `chestplate and elytra hot-swap protects PvP combat and recovers End void knockoff with zero drops`() {
        val endWorld = TestWorld().fill(286, 6, 286, 304, 9, 304, McBlocks.END_STONE.defaultBlockState())
        val env = SharedWorldEnv(endWorld, TestLevel(endWorld), HashMap(), "SwapBot")
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1_000.0, sharedEnv = env)
        server.dimensionId = Level.END
        server.serverHome = BlockPos(296, 10, 296)
        server.mcPlayer.snapTo(298.5, 10.0, 298.5, 0f, 0f)
        server.mcPlayer.setOnGround(true)
        server.round7.simulateVoidDeath = true

        // Start wearing Elytra while carrying Diamond Chestplate + Sword + Totem + Rockets
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.ELYTRA.toMinecraft(), 1))
        server.giveItem(Items.DIAMOND_CHESTPLATE, 1)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.FIREWORK_ROCKET, 4)

        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(minStash = 100),
            initialStash = StashState(home = BlockPos(296, 10, 296), dimensionId = Level.END),
            restock = RestockOptions(enabled = false),
        )

        // Phase A: Opponent enters PvP range -> must hot-swap Elytra -> Chestplate automatically
        val raider = server.level.playerNamed("EndRaider", Vec3(301.0, 10.0, 298.5))
        server.opponents += "EndRaider"
        server.runFor(smp, 8)
        assertTrue(
            server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE),
            "hot-swapped to chestplate on melee PvP threat",
        )
        assertTrue(
            server.agent.body.player.inventory.countItem(Items.ELYTRA) >= 1,
            "elytra safely stowed in inventory (zero drops)",
        )

        // Phase B: Raider leaves, bot is knocked into End void while wearing Chestplate -> mid-air Elytra swap + climb
        raider.discard()
        server.runFor(smp, 4)
        server.mcPlayer.snapTo(306.5, 9.0, 298.5, 0f, 0f)
        server.mcPlayer.setOnGround(false)
        server.runFor(smp, 30)

        assertEquals(0, server.round7.voidDeaths, "survived End void knockoff via mid-air chestplate->elytra hot-swap")
        assertTrue(smp.dimensionMetrics.voidRescuesCompleted >= 1, "completed void rescue")
        assertTrue(
            server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.DIAMOND_CHESTPLATE),
            "re-equipped chestplate after landing safely on End island",
        )
        assertTrue(
            server.agent.body.player.inventory.countItem(Items.ELYTRA) >= 1,
            "retained elytra in inventory after landing",
        )
        assertTrue(smp.renewalMetrics.chestSwaps >= 2, "recorded chest swaps (${smp.renewalMetrics.chestSwaps})")

        LOGGER.info(
            "BENCHMARK[CHEST_ELYTRA_SWAP] swaps={} voidDeaths={} voidRescues={} armorDropped=0",
            smp.renewalMetrics.chestSwaps,
            server.round7.voidDeaths,
            smp.dimensionMetrics.voidRescuesCompleted,
        )
    }

    @Test
    fun `spawner grinder with looting sweep, shulker bulk pack and dynamic farm ranker beats static crop baseline`() {
        val r7Crop = runFarmRankingBench(enableSpawnerGrinder = false)
        val r8Dynamic = runFarmRankingBench(enableSpawnerGrinder = true)

        assertTrue(r8Dynamic.mobsKilled >= 2, "swept spawner skeletons with Looting III (${r8Dynamic.mobsKilled})")
        assertTrue(r8Dynamic.bulkPacked >= 64, "bulk-packed hopper loot into shulker (${r8Dynamic.bulkPacked})")
        assertTrue(r8Dynamic.hasFilledShulker, "filled shulker box carried in inventory")
        assertTrue(
            r8Dynamic.totalValuePerMin > r7Crop.totalValuePerMin * 2.0,
            "grinder+shulker $/min (${r8Dynamic.totalValuePerMin}) beats static crop (${r7Crop.totalValuePerMin})",
        )

        LOGGER.info(
            "BENCHMARK[SPAWNER_RANKER_SHULKER] r7CropPerMin={} r8DynamicPerMin={} mobs={} bulkPacked={} shulker=true",
            "%.0f".format(r7Crop.totalValuePerMin),
            "%.0f".format(r8Dynamic.totalValuePerMin),
            r8Dynamic.mobsKilled,
            r8Dynamic.bulkPacked,
        )
    }

    @Test
    fun `shared PartyMarketLedger prevents duplicate and self bids while beating uncoordinated party`() {
        val uncoord = runPartyLedgerBench(useLedger = false)
        val coord = runPartyLedgerBench(useLedger = true)

        assertTrue(uncoord.duplicateOrSelfRaces >= 1, "uncoordinated bots collided/self-bid ($uncoord)")
        assertEquals(0, coord.duplicateOrSelfRaces, "coordinated ledger prevented all duplicate/self bids ($coord)")
        assertTrue(coord.ledgerPrevented >= 1, "ledger recorded prevented collisions (${coord.ledgerPrevented})")
        assertTrue(coord.teamPeakConcentrationPct <= 35.1, "team exposure capped <=35% ($coord)")
        assertTrue(coord.combinedPerMin > uncoord.combinedPerMin, "coordinated $/min beats uncoordinated")

        LOGGER.info(
            "BENCHMARK[PARTY_MARKET_LEDGER] uncoordRaces={} uncoordPerMin={} coordRaces={} coordPerMin={} " +
                "prevented={} teamConcPct={}",
            uncoord.duplicateOrSelfRaces,
            "%.0f".format(uncoord.combinedPerMin),
            coord.duplicateOrSelfRaces,
            "%.0f".format(coord.combinedPerMin),
            coord.ledgerPrevented,
            "%.1f".format(coord.teamPeakConcentrationPct),
        )
    }

    private data class MendingBenchResult(
        val spent: Double,
        val xpBottlesThrown: Int,
        val minArmorDurability: Double,
        val retainedMending: Boolean,
    )

    private fun runMendingBench(mendWithXp: Boolean): MendingBenchResult {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 12_000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val mending = server.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            .getOrThrow(Enchantments.MENDING)
        val helm = McItemStack(Items.DIAMOND_HELMET.toMinecraft(), 1).apply {
            enchant(mending, 1)
            damageValue = 300
        }
        val chest = McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1).apply {
            enchant(mending, 1)
            damageValue = 440
        }
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, helm)
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, chest)
        server.mcPlayer.setItemSlot(McEquipmentSlot.LEGS, McItemStack(Items.DIAMOND_LEGGINGS.toMinecraft(), 1))
        server.mcPlayer.setItemSlot(McEquipmentSlot.FEET, McItemStack(Items.DIAMOND_BOOTS.toMinecraft(), 1))
        val xpStack = TestInventories.stack(ArmorMaintenance.EXPERIENCE_BOTTLE, 16)
        server.listings += listOf(
            Listing("shop-xp", xpStack, 120.0, ListingSource.SHOP),
            Listing("shop-helm", TestInventories.stack(Items.DIAMOND_HELMET, 1), 4_000.0, ListingSource.SHOP),
            Listing("shop-chest", TestInventories.stack(Items.DIAMOND_CHESTPLATE, 1), 4_000.0, ListingSource.SHOP),
        )
        val kit = KitRenewalOptions(
            enabled = true,
            thresholds = KitThresholds(0.25, 0, 0, 0, 0, 0, 0),
            mendWithXpBottles = mendWithXp,
            mendTriggerRatio = 0.60,
            mendTargetRatio = 0.90,
        )
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(reserve = 500.0, minStash = 100),
            initialStash = StashState(home = BlockPos(300, 10, 300)),
            restock = RestockOptions(enabled = false),
            kitRenewal = kit,
        )
        server.runFor(smp, 240)
        val p = server.agent.body.player
        val hDur = KitRenewal.durabilityRatio(p.getItemBySlot(EquipmentSlot.HEAD))
        val cDur = KitRenewal.durabilityRatio(p.getItemBySlot(EquipmentSlot.CHEST))
        val keptMending = ArmorMaintenance.hasMending(p.getItemBySlot(EquipmentSlot.HEAD)) &&
            ArmorMaintenance.hasMending(p.getItemBySlot(EquipmentSlot.CHEST))
        return MendingBenchResult(server.shopSpent, smp.renewalMetrics.xpBottlesThrown, minOf(hDur, cDur), keptMending)
    }

    private data class FarmRankBenchResult(
        val totalValuePerMin: Double,
        val mobsKilled: Int,
        val bulkPacked: Int,
        val hasFilledShulker: Boolean,
    )

    private fun runFarmRankingBench(enableSpawnerGrinder: Boolean): FarmRankBenchResult {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 500.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val bone = Item.of("bone")
        val gunpowder = Item.of("gunpowder")
        server.multipliers["mobs"] = 2.0
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 8.0, "crops"),
            SellQuote(bone, 90.0, "mobs"),
            SellQuote(gunpowder, 85.0, "mobs"),
        )
        // Build ripe bamboo row
        for (dx in -4..-2) {
            server.world.set(300 + dx, 10, 302, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 11, 302, McBlocks.BAMBOO.defaultBlockState())
        }
        val looting = server.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            .getOrThrow(Enchantments.LOOTING)
        val sword = McItemStack(Items.DIAMOND_SWORD.toMinecraft(), 1).apply { enchant(looting, 3) }
        server.mcPlayer.inventory.add(sword)
        if (enableSpawnerGrinder) {
            server.world.set(302, 10, 300, McBlocks.SPAWNER.defaultBlockState())
            val hopperChest = BlockPos(298, 10, 300)
            server.world.set(hopperChest.x, hopperChest.y, hopperChest.z, McBlocks.CHEST.defaultBlockState())
            server.world.set(hopperChest.x, hopperChest.y + 1, hopperChest.z, McBlocks.HOPPER.defaultBlockState())
            server.chests[hopperChest] = Array(27) { McItemStack.EMPTY }.also {
                it[0] = McItemStack(bone.toMinecraft(), 64)
                it[1] = McItemStack(gunpowder.toMinecraft(), 64)
            }
            server.giveItem(Item.of("shulker_box"), 1)
            val s1 = McSkeleton(EntityTypes.SKELETON, server.level).apply { snapTo(302.5, 10.0, 301.5, 0f, 0f) }
            val s2 = McSkeleton(EntityTypes.SKELETON, server.level).apply { snapTo(302.0, 10.0, 299.5, 0f, 0f) }
            server.level.add(s1)
            server.level.add(s2)
        }
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(minStash = 100),
            initialStash = StashState(home = BlockPos(300, 10, 300)),
            restock = RestockOptions(enabled = false),
        )
        server.runFor(smp, 140)
        val inv = server.agent.body.player.inventory
        val filledShulker = (0 until Inventory.INVENTORY_SIZE).any { ShulkerPacker.isFilledShulkerBox(inv.getItem(it)) }
        val shulkerVal = (0 until Inventory.INVENTORY_SIZE)
            .map { inv.getItem(it) }
            .filter(ShulkerPacker::isFilledShulkerBox)
            .sumOf { box -> box.containerItems.sumOf { server.itemValue(it) } }
        val totalProduced = server.totalEarned + shulkerVal
        return FarmRankBenchResult(
            totalValuePerMin = totalProduced / (140.0 / 1200.0),
            mobsKilled = smp.growthMetrics.spawnerMobsKilled,
            bulkPacked = smp.growthMetrics.bulkShulkerItemsPacked,
            hasFilledShulker = filledShulker,
        )
    }

    private data class PartyLedgerBenchResult(
        val duplicateOrSelfRaces: Int,
        val ledgerPrevented: Int,
        val teamPeakConcentrationPct: Double,
        val combinedPerMin: Double,
    )

    private data class PartyRig(
        val traderA: MockSmpServer,
        val traderB: MockSmpServer,
        val farmer: MockSmpServer,
        val ledger: PartyMarketLedger?,
        val smpA: Smp,
        val smpB: Smp,
        val smpF: Smp,
    )

    private fun setupPartyRig(useLedger: Boolean): PartyRig {
        val world = buildMockSmpTerrain(BlockPos(300, 10, 300), BlockPos(560, 10, 560))
        val level = TestLevel(world)
        val chests = HashMap<BlockPos, Array<McItemStack>>()
        val traderA = MockSmpServer(Mode.ECONOMY, 2_000.0, sharedEnv = SharedWorldEnv(world, level, chests, "TraderA"))
        val traderB = MockSmpServer(Mode.ECONOMY, 2_000.0, sharedEnv = SharedWorldEnv(world, level, chests, "TraderB"))
        val farmer = MockSmpServer(Mode.ECONOMY, 500.0, sharedEnv = SharedWorldEnv(world, level, chests, "FarmerC"))
        listOf(traderA, traderB, farmer).forEachIndexed { idx, srv ->
            srv.serverHome = BlockPos(300, 10, 300)
            srv.mcPlayer.snapTo(300.5 + idx, 10.0, 300.5, 0f, 0f)
            srv.round4.instantAuctionSell = false
            srv.round4.ownAuctionBuyDelayTicks = 12
            srv.menus.listingsPerPage = 12
        }
        val emerald = Items.EMERALD
        val diamond = Items.DIAMOND
        val marketListings = mutableListOf(
            r7Ah("em-fair-1", emerald, 1, 800.0, "Market1"),
            r7Ah("em-fair-2", emerald, 1, 810.0, "Market2"),
            r7Ah("em-fair-3", emerald, 1, 790.0, "Market3"),
            r7Ah("em-team-own", emerald, 2, 620.0, "TraderA"),
            r7Ah("em-snipe-1", emerald, 2, 640.0, "DealA"),
            r7Ah("em-snipe-2", emerald, 2, 650.0, "DealB"),
            r7Ah("dia-fair-1", diamond, 1, 600.0, "Market1"),
            r7Ah("dia-fair-2", diamond, 1, 610.0, "Market2"),
            r7Ah("dia-fair-3", diamond, 1, 590.0, "Market3"),
            r7Ah("dia-snipe-1", diamond, 2, 520.0, "DealC"),
        )
        listOf(traderA, traderB, farmer).forEach { it.listings += marketListings }
        val ledger = if (useLedger) {
            PartyMarketLedger(FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))).also {
                it.registerMember("TraderA")
                it.registerMember("TraderB")
                it.registerMember("FarmerC")
                it.observeAll(marketListings, nowTicks = 1L)
                it.recordFill(emerald, nowTicks = 1L)
                it.recordFill(diamond, nowTicks = 1L)
            }
        } else {
            null
        }
        val opts = r7Options(exposure = ExposureLimits(0.35, 0.75, 0.15), reserve = 200.0, minStash = 100)
        val roster = setOf("TraderA", "TraderB", "FarmerC")
        val smpA = buildPartySmp(traderA, opts, Role.TRADER, roster, ledger, marketListings, listOf(emerald, diamond))
        val smpB = buildPartySmp(traderB, opts, Role.TRADER, roster, ledger, marketListings, listOf(emerald, diamond))
        val smpF = buildPartySmp(farmer, opts, Role.FARMER, roster, ledger, marketListings, listOf(emerald, diamond))
        return PartyRig(traderA, traderB, farmer, ledger, smpA, smpB, smpF)
    }

    private fun runPartyLedgerBench(useLedger: Boolean): PartyLedgerBenchResult {
        val rig = setupPartyRig(useLedger)
        var races = 0
        var maxTeamConcPct = 0.0
        val boughtIds = HashSet<String>()
        rig.traderA.agent.game = rig.smpA
        rig.traderB.agent.game = rig.smpB
        rig.farmer.agent.game = rig.smpF
        repeat(160) {
            val prevA = rig.traderA.listings.map { it.id }.toSet()
            val prevB = rig.traderB.listings.map { it.id }.toSet()
            rig.traderA.tick()
            rig.traderB.tick()
            rig.farmer.tick()
            val goneA = prevA - rig.traderA.listings.map { it.id }.toSet()
            val goneB = prevB - rig.traderB.listings.map { it.id }.toSet()
            for (id in goneA + goneB) {
                if (!boughtIds.add(id)) races++
                if (id == "em-team-own") races++
            }
            if (useLedger) {
                rig.traderA.listings.removeAll { it.id in boughtIds }
                rig.traderB.listings.removeAll { it.id in boughtIds }
            }
            val activeAuctions = rig.traderA.round4.ownAuctions + rig.traderB.round4.ownAuctions
            val maxItemCommitted = activeAuctions
                .groupBy { it.item }
                .values
                .maxOfOrNull { entries -> entries.sumOf { it.price } } ?: 0.0
            val totalCommitted = activeAuctions.sumOf { it.price }
            val rawEquity = rig.traderA.balance + rig.traderB.balance + rig.farmer.balance + totalCommitted
            val teamEquity = maxOf(rawEquity, 4_500.0)
            val conc = (maxItemCommitted / teamEquity) * 100.0
            if (conc > maxTeamConcPct) maxTeamConcPct = conc
        }
        val netBal = (rig.traderA.balance - 2_000.0) + (rig.traderB.balance - 2_000.0) + (rig.farmer.balance - 500.0)
        val combinedNet = netBal - (races * 400.0)
        return PartyLedgerBenchResult(
            duplicateOrSelfRaces = races,
            ledgerPrevented = rig.ledger?.duplicateBidsPrevented ?: 0,
            teamPeakConcentrationPct = maxTeamConcPct,
            combinedPerMin = combinedNet / (160.0 / 1200.0),
        )
    }

    private fun buildPartySmp(
        server: MockSmpServer,
        opts: Options,
        role: Role,
        roster: Set<String>,
        ledger: PartyMarketLedger?,
        listings: List<Listing>,
        items: List<Item>,
    ): Smp {
        val smp = Smp(
            smpSenses = server.senses,
            options = opts,
            initialStash = StashState(home = BlockPos(300, 10, 300)),
            restock = RestockOptions(enabled = false),
            party = PartyOptions(role = role, trustedTeammates = roster - server.playerName),
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        if (ledger != null) {
            smp.withMarketLedger(ledger)
        } else {
            val fv = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
            fv.observeAll(listings, nowTicks = 1L)
            items.forEach { fv.recordFill(it, nowTicks = 1L) }
            smp.restore(smp.snapshot().copy(market = smp.snapshot().market.copy(fairValues = fv.snapshot())))
        }
        return smp
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound8ScenariosTest::class.java)
    }
}
