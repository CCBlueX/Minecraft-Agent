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

import kotlin.test.assertNotEquals
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.alchemy.Potions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpDimensionTest {

    @Test
    fun `harvests the Nether and the End and uses only the chest of the dimension it is in`() {
        val overworldChest = BlockPos(298, 10, 300)
        val netherChest = BlockPos(299, 10, 300)
        val server = homeServer()
        server.placeChest(overworldChest)
        server.placeChest(netherChest)
        prepareNether(server)
        val smp = smpOf(server.senses, quickOptions(minStash = 4))
        val stashes = listOf(
            StashState(HOME, netherChest, dimensionId = Level.NETHER),
            StashState(HOME, overworldChest, dimensionId = Level.OVERWORLD),
        )
        smp.restore(SmpSnapshot(BasesSnapshot(stashes.associateBy { it.dimensionId })))

        server.runFor(smp, 160)
        val fromNether = smp.done("DimensionHarvest")
        assertTrue(fromNether >= 3, "gathered $fromNether in the Nether")
        assertEquals(netherChest, smp.running.stash.chest)
        assertTrue(server.combat.blazesKilled >= 1, "hunted the blaze")

        server.dimensionId = Level.END
        server.place(McBlocks.CHORUS_FLOWER, BlockPos(302, 10, 302))
        server.place(McBlocks.CHORUS_PLANT, BlockPos(303, 10, 302))
        server.runFor(smp, 90)
        assertTrue(smp.done("DimensionHarvest") > fromNether, "gathered chorus in the End")
        assertNull(smp.running.stash.chest, "has no chest in the End")
        assertTrue(server.totalEarned > 0.0, "sold what it gathered")
    }

    @Test
    fun `stores valuables before an End portal and flies back out of the void`() {
        val idle = islandServer("IdleBot")
        idle.fallOffIsland()
        repeat(25) { idle.tick() }
        assertEquals(1, idle.combat.voidDeaths, "the void kills who does nothing")
        assertEquals(0, idle.carried(Items.DIAMOND))

        val server = islandServer("EndBot")
        server.wear(Items.ELYTRA)
        server.giveItem(Items.FIREWORK_ROCKET, 4)
        val smp = smpOf(server.senses, quickOptions(), StashState(END_HOME, dimensionId = Level.END))
        server.runFor(smp, 30)
        server.fallOffIsland()
        server.runFor(smp, 40)

        val stored = server.enderChest.filter { it.toAgent().`is`(Items.DIAMOND) }.sumOf { it.count }
        assertEquals(0, server.combat.voidDeaths)
        assertTrue(smp.done("PrePortalStash") >= 1, "used the ender chest before the portal")
        assertTrue(smp.count(Stat.VOID_RESCUES) >= 1)
        assertEquals(12, stored + server.carried(Items.DIAMOND), "kept every diamond")
    }

    @Test
    fun `throws a pearl back to the island when it has no elytra`() {
        val server = homeServer(env = endIsland("PearlBot"), home = END_HOME)
        server.dimensionId = Level.END
        server.giveItem(Items.ENDER_PEARL, 2)
        server.fallOffIsland(y = 8.0)

        val session = Session(server.agent, server.senses, SmpConfig())
        val recovery = Flight(session).leaveVoid(Vec3.atBottomCenterOf(END_HOME))

        assertEquals(VoidRecovery.PEARL_BACK, recovery)
        assertFalse(server.agent.body.level.isOverVoid(server.agent.body.player.blockPosition()))
    }

    @Test
    fun `keeps safeWalk enabled past the navigator tick in the End`() {
        val edge = homeServer(env = endIsland("EdgeBot"), home = END_HOME)
        edge.dimensionId = Level.END
        edge.mcPlayer.snapTo(304.5, 10.0, 296.5, 0f, 0f)
        edge.mcPlayer.setOnGround(true)
        val edgeSmp = smpOf(edge.senses, quickOptions(), StashState(END_HOME, dimensionId = Level.END))
        edge.runFor(edgeSmp, 2)
        assertTrue(edge.body.safeWalk, "safeWalk near the End void was overwritten by the navigator")

        val harvester = homeServer(env = endIsland("ChorusBot"), home = END_HOME)
        harvester.dimensionId = Level.END
        harvester.mcPlayer.snapTo(296.5, 10.0, 296.5, 0f, 0f)
        harvester.mcPlayer.setOnGround(true)
        harvester.place(McBlocks.CHORUS_FLOWER, BlockPos(301, 10, 296))
        val harvestSmp = smpOf(harvester.senses, quickOptions(), StashState(END_HOME, dimensionId = Level.END))
        var safeWalkedWhileHarvesting = false
        repeat(20) {
            harvester.runFor(harvestSmp, 1)
            if (harvestSmp.phase == "DimensionHarvest" && harvester.body.safeWalk) safeWalkedWhileHarvesting = true
        }
        assertTrue(safeWalkedWhileHarvesting, "safeWalk during End chorus harvest was overwritten by the navigator")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `jumps a gap in the End without calling it a fall`() {
        val server = homeServer(env = endIsland("JumpBot"), home = END_HOME)
        server.dimensionId = Level.END
        for (y in 6..9) for (z in 290..300) server.place(McBlocks.AIR, BlockPos(300, y, z))
        server.giveItem(Items.ELYTRA, 1)
        server.giveItem(Items.FIREWORK_ROCKET, 4)
        server.giveItem(Items.ENDER_PEARL, 2)
        val smp = smpOf(server.senses, quickOptions(), StashState(END_HOME, dimensionId = Level.END))
        server.runFor(smp, 2)

        server.mcPlayer.snapTo(300.5, 11.0, 296.5, 0f, 0f)
        server.mcPlayer.setOnGround(false)
        server.mcPlayer.deltaMovement = McVec3(0.25, 0.1, 0.0)
        server.agent.tick()
        assertNotEquals("VoidRescue", smp.phase)
        assertEquals(0, server.pearlsThrown)
        assertEquals(0, server.combat.rocketsFired)
    }

    private fun prepareNether(server: MockSmpServer) {
        server.dimensionId = Level.NETHER
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.place(McBlocks.NETHER_QUARTZ_ORE, BlockPos(302, 10, 301))
        server.place(McBlocks.NETHER_GOLD_ORE, BlockPos(303, 10, 300))
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(302.5, 10.0, 299.5, 0f, 0f) })
        server.sellQuotes += listOf(
            SellQuote(Item.of("quartz"), 45.0, "default"),
            SellQuote(Item.of("gold_nugget"), 20.0, "default"),
            SellQuote(Items.BLAZE_ROD, 120.0, "default"),
            SellQuote(Items.CHORUS_FRUIT, 65.0, "default"),
        )
    }

    private fun islandServer(name: String): MockSmpServer {
        val server = homeServer(env = endIsland(name), home = END_HOME)
        server.dimensionId = Level.END
        server.combat.simulateVoidDeath = true
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.place(McBlocks.END_PORTAL, BlockPos(300, 10, 302))
        server.giveItem(Items.DIAMOND, 12)
        return server
    }
}
