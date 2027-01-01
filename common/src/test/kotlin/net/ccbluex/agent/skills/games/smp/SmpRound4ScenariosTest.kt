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
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import kotlin.math.floor
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end Round 4 SMP benchmarks: active `/ah` undercut repricing and direct-sell floor reclamation with 100% slot
 * reuse, 3-trip 192-item partial buy-order delivery, blast-cover / shield-disable / combat-tag elytra disengage PvP
 * counterplay, and a 3-bot Co-op team (`FARMER` + `TRADER` + `WATCHER`) sharing one world and chest.
 *
 * @agent gemini-4-neon
 */
class SmpRound4ScenariosTest {

    @Test
    fun `undercut auction repricing beats stuck baseline with 100pct slot reuse, floor guard and order posting`() {
        val baseline = SmpRound4Fixtures.runAuctionLifecycleBenchmark(enableRepricing = false)
        val active = SmpRound4Fixtures.runAuctionLifecycleBenchmark(enableRepricing = true)

        assertEquals(0.0, baseline.server.auctionRevenue, 1e-6, "stuck R3 listing stays unsold when undercut")
        assertTrue(active.smp.auctionMetrics.auctionsRepriced >= 1, "repriced undercut listing")
        assertTrue(active.smp.auctionMetrics.auctionsReclaimed >= 1, "reclaimed listing at /sell floor")
        assertTrue(active.smp.auctionMetrics.salesCompleted >= 2, "freed & reused single slot across sales")
        assertTrue(active.smp.auctionMetrics.realizedProfit >= 10_000.0, "credited realized AH profit")
        assertTrue(active.smp.auctionMetrics.ordersPosted >= 1, "posted profitable raw-input buy order")
        assertTrue(active.server.round4.postedOrdersLog.isNotEmpty(), "dispatched /order create command")
        assertTrue(
            active.server.auctionSalesLog.all { (_, price) -> price > 3840.0 },
            "never sold on /ah below $3840 direct /sell floor: ${active.server.auctionSalesLog}",
        )
        assertTrue(
            active.revenue >= baseline.revenue * 2.0,
            "R4 (${active.revenue}) >= 2x R3 (${baseline.revenue})",
        )
        assertTrue(
            active.perMin >= baseline.perMin * 2.0,
            "R4 $/min (${active.perMin}) >= 2x R3 $/min (${baseline.perMin})",
        )
        LOGGER.info(
            "BENCHMARK[AUCTION_REPRICE] r3PerMin={} r4PerMin={} reprices={} floorReclaims={} sales={} ordersPosted={}",
            "%.0f".format(baseline.perMin),
            "%.0f".format(active.perMin),
            active.smp.auctionMetrics.auctionsRepriced,
            active.smp.auctionMetrics.auctionsReclaimed,
            active.smp.auctionMetrics.salesCompleted,
            active.smp.auctionMetrics.ordersPosted,
        )
    }

    @Test
    fun `multi-trip partial buy-order delivery fills 192 items across 3 constrained trips with zero stranded stock`() {
        val (server, smp, chest) = SmpRound4Fixtures.buildPartialOrderMultiTripScenario()
        server.runFor(smp, 240)

        val remainingOrder = server.buyOrders.single().remaining
        val chestLeft = server.chests[chest]?.sumOf { if (it.isEmpty) 0 else it.count } ?: 0
        val invLeft = server.agent.body.player.inventory.countItem(Items.DRIED_KELP_BLOCK)
        assertEquals(0, remainingOrder, "192/192 buy order 100% filled across 3 trips")
        assertEquals(0, chestLeft, "all 3 stacks withdrawn from vault chest")
        assertEquals(0, invLeft, "zero stranded items left in inventory")
        assertEquals(192 * 240.0, server.orderRevenue, 1e-6, "full order payout earned")
        assertEquals(0, smp.auctionMetrics.partialOrdersActive, "partial tracker closed cleanly")
        val orderTrips = server.commandLog.count { it == "/orders" }
        assertTrue(orderTrips >= 3, "completed across 3 separate delivery trips ($orderTrips)")
        LOGGER.info(
            "BENCHMARK[PARTIAL_ORDER_TRIPS] trips={} filledPct=100.0% rev={} stranded={}",
            orderTrips,
            "%.0f".format(server.orderRevenue),
            invLeft,
        )
    }

    @Test
    fun `blast-cover block, axe shield-disable and combat-tag elytra disengage retain HP with zero violations`() {
        val (blastCovers, r3Hp, r4Hp) = verifyBlastCoverDefense()
        val (shieldsBroken, swordHits) = verifyAxeShieldDisableDuel()
        val disengage = verifyCombatTagElytraDisengage()
        assertTrue(r4Hp > r3Hp + 8.0, "blast cover retained >8 more HP (r3=$r3Hp, r4=$r4Hp)")
        LOGGER.info(
            "BENCHMARK[PVP_COUNTERPLAY] r3Hp={} r4Hp={} blastCovers={} shieldsBroken={} " +
                "swordPunish={} pearls={} rockets={} escapeDist={} tagViolations={}",
            "%.1f".format(r3Hp),
            "%.1f".format(r4Hp),
            blastCovers,
            shieldsBroken,
            swordHits,
            disengage.pearls,
            disengage.rockets,
            "%.1f".format(disengage.escapeDist),
            disengage.violations,
        )
    }

    private fun verifyBlastCoverDefense(): Triple<Int, Double, Double> {
        val blastServer = MockSmpServer(mode = Mode.ECONOMY)
        blastServer.serverHome = BlockPos(260, 10, 260)
        blastServer.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        blastServer.world.set(303, 9, 300, McBlocks.OBSIDIAN.defaultBlockState())
        val crystal = SmpRound4Fixtures.spawnEndCrystal(blastServer, 303.5, 10.0, 300.5)
        blastServer.giveItem(Items.OBSIDIAN, 4)
        blastServer.giveItem(Items.TOTEM_OF_UNDYING, 1)
        val origin = Vec3(crystal.x, crystal.y, crystal.z)
        assertTrue(BlastCover.isFeetExposed(blastServer.agent.body.level, blastServer.agent.body.player, origin))
        val r3Hp = remainingHpAfterCrystalBlast(blastServer, origin)
        val blastSmp = Smp(blastServer.senses, restock = RestockOptions(enabled = false))
        blastServer.runFor(blastSmp, 3)
        assertTrue(blastServer.world.getBlockState(BlockPos(301, 10, 300)).`is`(Blocks.OBSIDIAN), "placed foot cover")
        assertTrue(blastSmp.defenseMetrics.blastCoversPlaced >= 1, "counted blast cover placement")
        assertFalse(BlastCover.isFeetExposed(blastServer.agent.body.level, blastServer.agent.body.player, origin))
        val r4Hp = remainingHpAfterCrystalBlast(blastServer, origin)
        return Triple(blastSmp.defenseMetrics.blastCoversPlaced, r3Hp, r4Hp)
    }

    private fun remainingHpAfterCrystalBlast(server: MockSmpServer, origin: Vec3): Double {
        val level = server.agent.body.level
        val player = server.agent.body.player
        val box = player.boundingBox
        val source = origin.add(0.0, 0.25, 0.0)
        val xs = listOf(box.minX, (box.minX + box.maxX) * 0.5, box.maxX)
        val ys = listOf(box.minY + 0.1, (box.minY + box.maxY) * 0.5, box.maxY - 0.1)
        val zs = listOf(box.minZ, (box.minZ + box.maxZ) * 0.5, box.maxZ)
        val samples = xs.flatMap { x -> ys.flatMap { y -> zs.map { z -> Vec3(x, y, z) } } }
        val clear = samples.count { sample ->
            level.clip(ClipContext(source, sample, ClipContext.Block.COLLIDER, player)).type != HitResult.Type.BLOCK
        }
        val exposure = clear.toDouble() / samples.size
        val dist = player.position().distanceTo(origin)
        val impact = (1.0 - dist / 12.0).coerceAtLeast(0.0) * exposure
        val rawDamage = floor((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0)
        val mitigated = rawDamage * 0.25
        return (20.0 - mitigated).coerceAtLeast(0.0)
    }

    private fun verifyAxeShieldDisableDuel(): Pair<Int, Int> {
        val duelServer = MockSmpServer(mode = Mode.ECONOMY)
        duelServer.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        duelServer.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, McItemStack(Items.DIAMOND_HELMET.toMinecraft()))
        duelServer.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft()))
        duelServer.giveItem(Items.DIAMOND_SWORD, 1)
        duelServer.giveItem(Items.DIAMOND_AXE, 1)
        val blocker = SmpRound4Fixtures.spawnBlockingOpponent(duelServer, "ShieldDuelist", Vec3(302.5, 10.0, 300.5))
        val duelSmp = Smp(duelServer.senses, restock = RestockOptions(enabled = false))
        duelServer.runFor(duelSmp, 8)
        assertFalse(blocker.isUsingItem, "enemy shield disabled")
        assertTrue(duelSmp.defenseMetrics.shieldsDisabled >= 1, "recorded shield disable")
        assertTrue(duelServer.round4.shieldsBrokenCount >= 1, "axe hit broke shield")
        assertTrue(duelServer.round4.followUpSwordHits >= 1, "swapped back to sword for follow-up strike")
        assertEquals(Items.DIAMOND_AXE, duelServer.round4.attackWeaponsLog.first(), "opened with axe")
        assertTrue(Items.DIAMOND_SWORD in duelServer.round4.attackWeaponsLog, "punished with sword")
        return duelSmp.defenseMetrics.shieldsDisabled to duelServer.round4.followUpSwordHits
    }

    private data class DisengageStats(val pearls: Int, val rockets: Int, val escapeDist: Double, val violations: Int)

    private fun verifyCombatTagElytraDisengage(): DisengageStats {
        val fleeServer = MockSmpServer(mode = Mode.ECONOMY, warmupDurationTicks = 25, combatTagDurationTicks = 80)
        val home = BlockPos(260, 10, 260)
        fleeServer.serverHome = home
        fleeServer.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        fleeServer.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.ELYTRA.toMinecraft()))
        fleeServer.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft()))
        fleeServer.giveItem(Items.TOTEM_OF_UNDYING, 1)
        fleeServer.giveItem(Items.ENDER_PEARL, 1)
        fleeServer.giveItem(Items.FIREWORK_ROCKET, 6)
        val hunter = fleeServer.level.playerNamed("OvergearedHunter", Vec3(305.5, 10.0, 300.5))
        hunter.setItemSlot(McEquipmentSlot.HEAD, McItemStack(Items.NETHERITE_HELMET.toMinecraft()))
        hunter.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.NETHERITE_CHESTPLATE.toMinecraft()))
        hunter.setItemSlot(McEquipmentSlot.MAINHAND, McItemStack(Items.NETHERITE_SWORD.toMinecraft()))
        fleeServer.opponents += "OvergearedHunter"
        val fleeSmp = Smp(
            smpSenses = fleeServer.senses,
            options = Options(teleport = TeleportOptions(warmupTicks = 25, settleTicks = 2)),
            restock = RestockOptions(enabled = false),
        )
        fleeServer.runFor(fleeSmp, 2)
        fleeServer.triggerTotemPop(hunter)
        fleeServer.runFor(fleeSmp, 3)
        hunter.snapTo(fleeServer.mcPlayer.x + 8.0, fleeServer.mcPlayer.y, fleeServer.mcPlayer.z, 0f, 0f)
        fleeServer.runFor(fleeSmp, 25)
        val escapeDist = fleeServer.mcPlayer.distanceTo(hunter).toDouble()
        assertTrue(fleeServer.pearlsThrown >= 1, "threw spacing pearl")
        assertTrue(fleeServer.round4.rocketsFired >= 1, "fired elytra disengage rocket")
        assertTrue(fleeSmp.defenseMetrics.elytraEscapes >= 1, "recorded elytra escape burst")
        assertTrue(escapeDist >= 24.0, "opened safe elytra distance ($escapeDist)")
        assertEquals(0, fleeServer.combatTagViolations, "zero tag violations during disengage")
        fleeServer.runFor(fleeSmp, 160)
        assertEquals(0, fleeServer.combatTagViolations, "zero tag violations through /home")
        assertTrue(home.closerToCenterThan(fleeServer.agent.body.player.position(), 8.0), "returned /home safely")
        return DisengageStats(
            pearls = fleeServer.pearlsThrown,
            rockets = fleeServer.round4.rocketsFired,
            escapeDist = escapeDist,
            violations = fleeServer.combatTagViolations,
        )
    }

    @Test
    fun `3-bot co-op team coordinates farmer, trader and watcher roles, blocks TPA traps and evacuates on raid`() {
        val team = SmpRound4Fixtures.buildCoopThreeBotTeam()

        // Inject untrusted TPA traps + unbanked-loot TPA onto Watcher
        team.watcher.giveItem(Items.DIAMOND, 4)
        team.watcherSmp.onServerMessage("§cLavaTrapper has requested that you teleport to them.")
        team.watcherSmp.onServerMessage("§eRandomStranger has requested to teleport to you.")
        team.watcherSmp.onServerMessage("§aCoopTrader has requested to teleport to you.")

        val econStart = team.trader.ticksElapsed
        team.tickAll(360)
        val econTicks = (team.trader.ticksElapsed - econStart).coerceAtLeast(1)

        assertTrue(team.farmerSmp.survivalMetrics.cropsHarvested >= 8, "FARMER harvested cash crops")
        assertTrue(team.farmerSmp.partyMetrics.sharedDeposited >= 16, "FARMER deposited surplus into shared chest")
        assertTrue(team.traderSmp.partyMetrics.sharedPulled >= 16, "TRADER pulled surplus from shared chest")
        assertTrue(team.trader.totalEarned >= 700.0, "TRADER earned team revenue (${team.trader.totalEarned})")
        assertTrue(team.traderSmp.partyMetrics.consumablesStocked >= 1, "TRADER stocked team consumables")
        assertEquals(0, team.watcherSmp.partyMetrics.tpaAccepted, "zero traps or unbanked-loot TPAs accepted")
        assertTrue(team.watcherSmp.partyMetrics.tpaDenied >= 3, "denied all untrusted/unsafe TPA offers")
        val teamPerMin = team.trader.totalEarned / (econTicks / 1200.0)

        // Phase 2: Unknown raider approaches perimeter -> Watcher alerts team -> coordinated evacuation!
        val sharedChestTotemsBefore = team.farmer.chests[team.sharedChest]
            ?.sumOf { if (it.isEmpty) 0 else it.count } ?: 0
        team.watcher.level.playerNamed("BaseRaider", Vec3(322.5, 10.0, 300.5))
        team.tickAll(260)

        assertTrue(team.watcherSmp.partyMetrics.teamAlertsSent >= 1, "WATCHER sent team-chat raid alert")
        assertTrue(team.watcher.round4.teamChatLog.any { "RAID ALERT" in it }, "broadcasted RAID ALERT")
        assertTrue(team.watcherSmp.survivalMetrics.basesEvacuated >= 1, "WATCHER evacuated")
        assertTrue(team.farmerSmp.survivalMetrics.basesEvacuated >= 1, "FARMER evacuated on team alert")
        assertTrue(team.traderSmp.survivalMetrics.basesEvacuated >= 1, "TRADER evacuated on team alert")
        val totalViolations = team.farmer.combatTagViolations +
            team.trader.combatTagViolations +
            team.watcher.combatTagViolations
        assertEquals(0, totalViolations)
        LOGGER.info(
            "BENCHMARK[COOP_3BOT] teamPerMin={} farmerDeposited={} traderPulled={} stocked={} " +
                "tpaDenied={} alerts={} sharedBeforeRaid={} evacCount={}",
            "%.0f".format(teamPerMin),
            team.farmerSmp.partyMetrics.sharedDeposited,
            team.traderSmp.partyMetrics.sharedPulled,
            team.traderSmp.partyMetrics.consumablesStocked,
            team.watcherSmp.partyMetrics.tpaDenied,
            team.watcherSmp.partyMetrics.teamAlertsSent,
            sharedChestTotemsBefore,
            team.farmerSmp.survivalMetrics.basesEvacuated +
                team.traderSmp.survivalMetrics.basesEvacuated +
                team.watcherSmp.survivalMetrics.basesEvacuated,
        )
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound4ScenariosTest::class.java)
    }
}
