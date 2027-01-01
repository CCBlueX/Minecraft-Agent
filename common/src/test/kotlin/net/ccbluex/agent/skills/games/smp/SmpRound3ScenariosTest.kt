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

import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.effect.MobEffects
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end Round 3 SMP benchmarks: raced-auction invalidation and dynamic multiplier-shift profit-chain pivot,
 * multi-trap PvP escape with combat buffing and zero tag violations, shulker-prioritized multi-chest vault evacuation
 * with autonomous operational restocking, and self-expanding cash-crop farming with chest overflow.
 *
 * @agent gemini-4-neon
 */
class SmpRound3ScenariosTest {

    @Test
    fun `raced auction invalidates immediately and multiplier shift pivots to multi-step kelp block chain`() {
        val (server, smp) = SmpRound3Fixtures.buildRacedAndMultiplierScenario()

        server.runFor(smp, 120)
        assertTrue(smp.marketMetrics.listingsInvalidated >= 1, "blacklisted raced listing immediately")
        assertTrue(smp.metrics.flipsExecuted >= 1, "pivoted to backup flip without looping")
        assertTrue(server.orderRevenue >= 2880.0, "earned backup flip order revenue, got ${server.orderRevenue}")
        val ahOpens = server.commandLog.count { it == "/ah" }
        assertTrue(ahOpens <= 2, "did not loop on sold-out /ah listing (opened /ah $ahOpens times)")

        server.sellRevenue = 0.0
        server.giveItem(Items.KELP, 18)
        server.giveItem(Items.COAL, 4)
        val rawBaseline = 18 * 10.0
        server.multipliers["blocks"] = 2.8
        server.round3.scoreboardLines += "§bSell Multiplier (blocks): §a2.8x"
        val startTick = server.ticksElapsed
        server.runFor(smp, 260)

        assertTrue(smp.marketMetrics.multiplierShifts >= 1, "parsed live 2.8x blocks multiplier shift")
        assertTrue(smp.growthMetrics.chainsExecuted >= 1, "executed 2-hop kelp -> dried_kelp -> dried_kelp_block")
        assertTrue(smp.marketMetrics.kelpDried >= 18, "smoked raw kelp batch (${smp.marketMetrics.kelpDried})")
        assertTrue(server.sellRevenue >= 780.0, "2 dried_kelp_block @ 2.8x = $784, got ${server.sellRevenue}")
        val perMin = server.sellRevenue / ((server.ticksElapsed - startTick).coerceAtLeast(1) / 1200.0)
        LOGGER.info(
            "BENCHMARK[RACED_AND_PIVOT] ahOpens={} invalidated={} flips={} multShifts={} chains={} " +
                "rev={} rawBase={} speedup={}x perMin={}",
            ahOpens,
            smp.marketMetrics.listingsInvalidated,
            smp.metrics.flipsExecuted,
            smp.marketMetrics.multiplierShifts,
            smp.growthMetrics.chainsExecuted,
            "%.0f".format(server.sellRevenue),
            "%.0f".format(rawBaseline),
            "%.2f".format(server.sellRevenue / rawBaseline),
            "%.0f".format(perMin),
        )
    }

    @Test
    fun `escapes cobweb, lava and obsidian box traps with buffs, totem restock and zero tag violations`() {
        val scenario = SmpRound3Fixtures.buildTrapEscapeScenario()
        val server = scenario.server
        val smp = scenario.smp
        val home = scenario.home
        val trapPos = scenario.trapPos
        val attacker = scenario.attacker
        server.runFor(smp, 2)

        server.triggerTotemPop(attacker)
        smp.onActionBar("§cCombat: §f6s")
        val trapStartTick = server.ticksElapsed
        server.runFor(smp, 40)

        assertTrue(
            server.agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING),
            "immediately restocked spare totem into offhand while trapped",
        )
        assertTrue(server.mcPlayer.hasEffect(MobEffects.FIRE_RESISTANCE), "drank fire-resistance potion in lava trap")
        assertFalse(server.world.getBlockState(trapPos).`is`(Blocks.LAVA), "extinguished lava trap")
        assertFalse(server.world.getBlockState(trapPos.above()).`is`(Blocks.COBWEB), "cleared cobweb trap")
        assertTrue(server.round3.chorusTeleportsCount >= 1, "chorus-teleported out of obsidian box")
        assertTrue(server.mcPlayer.blockPosition().distManhattan(trapPos.toMinecraft()) >= 4, "escaped trap box")
        assertTrue(smp.defenseMetrics.trapsEscaped >= 1, "recorded trap escape")
        assertTrue(server.round3.buffsConsumedCount >= 2, "consumed fire-res + golden apple buffs")
        assertTrue(server.mcPlayer.absorptionAmount > 0f, "gained absorption hearts from golden apple")
        assertEquals(0, server.combatTagViolations, "zero blocked commands while trapped under combat tag")

        attacker.snapTo(420.5, 10.0, 420.5, 0f, 0f)
        val escapeTicks = server.ticksElapsed - trapStartTick
        server.runFor(smp, 220)
        assertEquals(0, server.combatTagViolations)
        assertTrue(home.closerToCenterThan(server.agent.body.player.position(), 6.0), "returned /home after tag")
        LOGGER.info(
            "BENCHMARK[TRAP_ESCAPE] escapeTicks={} waterClears={} chorusTps={} buffs={} totems={} violations={} hp={}",
            escapeTicks,
            server.round3.waterCleansCount,
            server.round3.chorusTeleportsCount,
            server.round3.buffsConsumedCount,
            smp.survivalMetrics.totemsRestocked,
            server.combatTagViolations,
            "%.1f".format(server.mcPlayer.health),
        )
    }

    @Test
    fun `shulker evacuation multiplies retained multi-chest vault wealth and auto-restocks survival kit`() {
        val baselineRetention = SmpRound3Fixtures.runMultiChestEvacuation(packShulkers = false)
        val result = SmpRound3Fixtures.runMultiChestEvacuationWithRestock()

        assertTrue(result.shulkersSaved >= 3, "rescued 2 filled shulkers + packed 1 shulker (${result.shulkersSaved})")
        assertTrue(result.retention >= 0.90, "retained >= 90% vault wealth, got ${result.retention}")
        assertTrue(
            result.retention > baselineRetention + 0.15,
            "shulker (${result.retention}) strongly beats non-shulker baseline ($baselineRetention)",
        )
        assertTrue(result.smp.marketMetrics.restocksCompleted >= 3, "auto-restocked consumables once safe")
        assertTrue(result.server.agent.body.player.inventory.countItem(Items.TOTEM_OF_UNDYING) >= 2, "restocked totems")
        assertTrue(result.server.agent.body.player.inventory.countItem(Items.ENDER_PEARL) >= 4, "restocked pearls")
        assertTrue(result.server.agent.body.player.inventory.countItem(Items.GOLDEN_APPLE) >= 4, "restocked gapples")
        assertEquals(0, result.server.combatTagViolations)
        LOGGER.info(
            "BENCHMARK[SHULKER_EVAC_RESTOCK] baselineRet={} shulkerRet={} shulkersSaved={} restocks={} bal={}",
            "%.1f%%".format(baselineRetention * 100.0),
            "%.1f%%".format(result.retention * 100.0),
            result.shulkersSaved,
            result.smp.marketMetrics.restocksCompleted,
            "%.0f".format(result.server.balance),
        )
    }

    @Test
    fun `self-expanding cash-crop farm grows plot footprint, yield per minute and stashes chest overflow`() {
        val (server, smp, home, overflowChest) = SmpRound3Fixtures.buildExpandingFarmScenario()
        val initialPlots = SmpRound3Fixtures.countCropBases(server, home)
        assertEquals(8, initialPlots)

        repeat(320) {
            server.runFor(smp, 1)
            if (smp.phase == "Idle" && smp.growthMetrics.cropsPlanted >= 8) return@repeat
        }
        val cycle1Harvest = smp.survivalMetrics.cropsHarvested
        val afterCycle1Plots = SmpRound3Fixtures.countCropBases(server, home)
        assertTrue(afterCycle1Plots > initialPlots, "expanded plot after cycle 1 ($initialPlots -> $afterCycle1Plots)")

        SmpRound3Fixtures.growAllCropBases(server, home)
        repeat(31) { server.giveItem(Items.BAMBOO, 64) }
        repeat(720) {
            server.runFor(smp, 1)
            if (smp.phase == "Idle" && smp.survivalMetrics.cropsHarvested > cycle1Harvest &&
                smp.growthMetrics.overflowStashed > 0
            ) {
                return@repeat
            }
        }
        val cycle2Harvest = smp.survivalMetrics.cropsHarvested - cycle1Harvest
        val finalPlots = SmpRound3Fixtures.countCropBases(server, home)
        val chestStored = server.chests[overflowChest]?.sumOf { if (it.isEmpty) 0 else it.count } ?: 0

        assertTrue(finalPlots >= initialPlots * 2, "doubled+ plot size ($initialPlots -> $finalPlots)")
        assertTrue(cycle2Harvest > cycle1Harvest, "cycle 2 yield ($cycle2Harvest) > cycle 1 ($cycle1Harvest)")
        assertTrue(smp.growthMetrics.cropsPlanted >= 8, "planted >= 8 stalks (${smp.growthMetrics.cropsPlanted})")
        assertTrue(chestStored > 0 && smp.growthMetrics.overflowStashed > 0, "stashed chest overflow ($chestStored)")
        LOGGER.info(
            "BENCHMARK[FARM_EXPANSION] plots={}->{}->{} planted={} c1Harvest={} c2Harvest={} chestOverflow={}",
            initialPlots,
            afterCycle1Plots,
            finalPlots,
            smp.growthMetrics.cropsPlanted,
            cycle1Harvest,
            cycle2Harvest,
            chestStored,
        )
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound3ScenariosTest::class.java)
    }
}
