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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpEvacuationTest {

    @Test
    fun `saves its valuables from a raid and builds a new base far away`() {
        val oldHome = BlockPos(298, 7, 298)
        val (server, stash) = raidedCellar(oldHome)
        val options = evacuation(warmupTicks = 40, settleTicks = 3, restock = RestockOptions())
        val smp = smpOf(server.senses, options, stash)

        val raider = server.level.playerNamed("BaseRaider", Vec3(oldHome.x + 14.0, 10.0, oldHome.z.toDouble()))
        server.place(McBlocks.AIR, oldHome.above(2))
        assertEquals(Raid.RAIDER_NEAR_BASE, Session(server.agent, server.senses, SmpConfig()).raidOn(stash))

        raider.snapTo(oldHome.x + 19.0, 10.0, oldHome.z.toDouble(), 0f, 0f)
        server.runFor(smp, 320)

        assertEquals(0, server.combatTagViolations)
        assertTrue(smp.done("Evacuating") >= 1)
        val saved = server.stashedEnderChestCount()
        assertTrue(saved >= 17, "saved $saved items")
        val newHome = assertNotNull(server.serverHome)
        val distance = newHome.distToCenterSqr(oldHome.x + 0.5, oldHome.y.toDouble(), oldHome.z + 0.5)
        assertTrue(distance >= 100.0 * 100.0, "moved from $oldHome to $newHome")
        assertTrue(assertNotNull(smp.session).stash.isSealed)
        assertTrue(server.setHomeConfirmCount >= 1)
    }

    private fun raidedCellar(home: BlockPos): Pair<MockSmpServer, StashState> {
        val server = MockSmpServer(warmupDurationTicks = 40, combatTagDurationTicks = 80).livingAt(home)
        val chest = home.east()
        val seal = home.above(2)
        server.place(McBlocks.AIR, home, home.above(), chest.above())
        server.place(McBlocks.COBBLESTONE, seal)
        val totem = mcStack(Items.TOTEM_OF_UNDYING)
        server.placeChest(chest, mcStack(Items.DIAMOND, 16), totem, totem.copy())
        server.giveItem(Items.STONE_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 24)
        server.giveItem(Items.CHEST, 1)
        return server to StashState(home = home, chest = chest, isSealed = true, sealPos = seal)
    }

    @Test
    fun `saves more in shulker boxes and buys its kit again`() {
        val (plainServer, plainStash) = richVault()
        val worth = plainServer.vaultWorth()
        val plain = smpOf(plainServer.senses, evacuation(packShulkers = false), plainStash)
        plainServer.runFor(plain, 380)
        val keptWithout = plainServer.stashedEnderChestValue() / worth

        val (server, stash) = richVault()
        stockShop(server)
        val smp = smpOf(server.senses, evacuation(restock = KIT), stash)
        server.runFor(smp, 520)
        val kept = server.stashedEnderChestValue() / worth

        val boxes = smp.count(Stat.SHULKERS_SAVED)
        assertTrue(boxes >= 3, "saved $boxes boxes, two full ones and one to pack")
        assertTrue(kept >= 0.90, "kept $kept of its wealth")
        assertTrue(kept > keptWithout + 0.15, "kept $kept with and $keptWithout without boxes")
        assertTrue(smp.done("Shopping") >= 3)
        assertTrue(server.carried(Items.TOTEM_OF_UNDYING) >= 2)
        assertTrue(server.carried(Items.ENDER_PEARL) >= 4)
        assertTrue(server.carried(Items.GOLDEN_APPLE) >= 4)
        assertEquals(0, server.combatTagViolations)
    }

    private fun evacuation(
        packShulkers: Boolean = true,
        warmupTicks: Int = 30,
        settleTicks: Int = 2,
        restock: RestockOptions = RestockOptions.NONE,
    ) = Options(
        teleport = TeleportOptions(warmupTicks = warmupTicks, settleTicks = settleTicks),
        economy = EconomyOptions(reserveBalance = 500.0, shopMenu = MenuSpec(pageDelayTicks = 2)),
        stash = StashOptions(packShulkers = packShulkers),
        restock = restock,
    )

    private fun richVault(): Pair<MockSmpServer, StashState> {
        val home = BlockPos(298, 10, 298)
        val server = MockSmpServer(warmupDurationTicks = 30, combatTagDurationTicks = 80).livingAt(home)
        val diamonds = List(26) { mcStack(Items.DIAMOND, 64) }
        server.placeChest(home.east(), *diamonds.toTypedArray(), mcStack(Item.of("shulker_box")))
        val content = List(2) { MockSmpItems.filledShulker(List(16) { mcStack(Items.DIAMOND, 64) }) } +
            List(6) { mcStack(Items.DIAMOND, 64) } + List(15) { mcStack(Items.TOTEM_OF_UNDYING) }
        server.placeChest(home.west(), *content.toTypedArray())
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 16)
        server.giveItem(Items.CHEST, 1)
        server.level.playerNamed("VaultRaider", Vec3(home.x + 16.0, 10.0, home.z.toDouble()))
        return server to StashState(home = home, chest = home.east())
    }

    private fun MockSmpServer.vaultWorth(): Double =
        chests.values.sumOf { chest -> chest.filter { !it.isEmpty }.sumOf { itemValue(it.toAgent()) } }

    private fun stockShop(server: MockSmpServer) {
        server.balance = 4000.0
        server.listings += listOf(
            shopOffer("totem", Items.TOTEM_OF_UNDYING, 1, 900.0),
            auction("totem-1", Items.TOTEM_OF_UNDYING, 1, 400.0),
            auction("totem-2", Items.TOTEM_OF_UNDYING, 1, 420.0),
            shopOffer("pearls", Items.ENDER_PEARL, 4, 250.0),
            shopOffer("apples", Items.GOLDEN_APPLE, 4, 300.0),
            shopOffer("coal", Items.COAL, 16, 120.0),
        )
    }

    private companion object {
        val KIT = RestockOptions(
            minTotems = 2,
            minEnderPearls = 4,
            minGoldenApples = 4,
            minFood = 0,
            minFuel = 8,
            restockTools = false,
        )
    }
}
