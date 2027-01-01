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
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Scenario builders and measurement helpers for [SmpRound3ScenariosTest].
 *
 * @agent gemini-4-neon
 */
internal object SmpRound3Fixtures {

    data class EvacRestockResult(
        val retention: Double,
        val shulkersSaved: Int,
        val smp: Smp,
        val server: MockSmpServer,
    )

    data class TrapScenario(
        val server: MockSmpServer,
        val smp: Smp,
        val home: BlockPos,
        val trapPos: BlockPos,
        val attacker: McPlayer,
    )

    data class FarmScenario(
        val server: MockSmpServer,
        val smp: Smp,
        val home: BlockPos,
        val overflowChest: BlockPos,
    )

    fun buildRacedAndMultiplierScenario(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 2000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.multipliers["blocks"] = 1.0
        server.multipliers["crops"] = 1.0
        server.listings += listOf(
            Listing("ah-raced", TestInventories.stack(Items.DRIED_KELP_BLOCK, 16), 900.0, ListingSource.AUCTION),
            Listing("ah-backup", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 800.0, ListingSource.AUCTION),
        )
        server.round3.racedListingIds += "ah-raced"
        server.buyOrders += listOf(
            BuyOrder("ord-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32),
            BuyOrder("ord-bamboo", Items.BAMBOO_BLOCK, 180.0, remaining = 32),
        )
        server.sellQuotes += listOf(
            SellQuote(Items.KELP, 10.0, "crops"),
            SellQuote(Items.DRIED_KELP, 12.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 140.0, "blocks"),
        )
        server.world.set(302, 10, 300, McBlocks.SMOKER.defaultBlockState())
        server.world.set(300, 10, 302, McBlocks.CRAFTING_TABLE.defaultBlockState())
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(
                    reserveBalance = 300.0,
                    minFlipMargin = 0.2,
                    minFlipProfit = 100.0,
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 2),
                    shopMenu = MenuSpec(pageDelayTicks = 2),
                    orderMenu = MenuSpec(pageDelayTicks = 2),
                ),
                farm = FarmOptions(dryKelp = false),
            ),
            restock = RestockOptions(enabled = false),
        )
        return server to smp
    }

    fun buildTrapEscapeScenario(): TrapScenario {
        val server = MockSmpServer(mode = Mode.ECONOMY, warmupDurationTicks = 40, combatTagDurationTicks = 120)
        val home = BlockPos(270, 10, 300)
        server.serverHome = home
        val trapPos = BlockPos(310, 10, 300)
        server.mcPlayer.snapTo(trapPos.x + 0.5, trapPos.y.toDouble(), trapPos.z + 0.5, 0f, 0f)
        server.mcPlayer.health = 10f
        for (dir in listOf(BlockPos(1, 0, 0), BlockPos(-1, 0, 0), BlockPos(0, 0, 1), BlockPos(0, 0, -1))) {
            val wall = trapPos.offset(dir.x, 0, dir.z)
            server.world.set(wall.x, wall.y, wall.z, McBlocks.OBSIDIAN.defaultBlockState())
            server.world.set(wall.x, wall.y + 1, wall.z, McBlocks.OBSIDIAN.defaultBlockState())
        }
        server.world.set(trapPos.x, trapPos.y + 2, trapPos.z, McBlocks.OBSIDIAN.defaultBlockState())
        server.world.set(trapPos.x, trapPos.y, trapPos.z, McBlocks.LAVA.defaultBlockState())
        server.world.set(trapPos.x, trapPos.y + 1, trapPos.z, McBlocks.COBWEB.defaultBlockState())
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1))
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.WATER_BUCKET, 1)
        server.giveItem(Items.SHEARS, 1)
        server.giveItem(Items.CHORUS_FRUIT, 2)
        server.giveItem(Items.GOLDEN_APPLE, 2)
        server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.FIRE_RESISTANCE))
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        val attacker = server.level.playerNamed("TrapPvper", Vec3(315.5, 10.0, 300.5))
        server.opponents += "TrapPvper"
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3)),
            restock = RestockOptions(enabled = false),
        )
        return TrapScenario(server, smp, home, trapPos, attacker)
    }

    fun buildExpandingFarmScenario(): FarmScenario {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 500.0)
        val home = BlockPos(300, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val overflowChest = BlockPos(299, 10, 300)
        server.world.set(overflowChest.x, overflowChest.y, overflowChest.z, McBlocks.CHEST.defaultBlockState())
        server.chests[overflowChest] = Array(27) { McItemStack.EMPTY }
        for (dx in 2..11) {
            server.world.set(300 + dx, 9, 300, McBlocks.DIRT.defaultBlockState())
            server.world.set(300 + dx, 9, 302, McBlocks.SAND.defaultBlockState())
            server.world.set(300 + dx, 9, 303, McBlocks.WATER.defaultBlockState())
            server.world.set(300 + dx, 10, 303, McBlocks.COBBLESTONE.defaultBlockState())
        }
        for (dx in 2..5) {
            server.world.set(300 + dx, 10, 300, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 11, 300, McBlocks.BAMBOO.defaultBlockState())
            server.world.set(300 + dx, 10, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            server.world.set(300 + dx, 11, 302, McBlocks.SUGAR_CANE.defaultBlockState())
        }
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                farm = FarmOptions(
                    range = 14.0,
                    replantGaps = true,
                    dryKelp = false,
                    expandFarm = true,
                    expandReserve = 0,
                    overflowToChest = true,
                ),
            ),
            initialStash = StashState(home = home, chest = overflowChest, isSealed = false),
            restock = RestockOptions(enabled = false),
        )
        return FarmScenario(server, smp, home, overflowChest)
    }

    fun runMultiChestEvacuation(packShulkers: Boolean): Double {
        val (server, stash, totalValue) = buildMultiChestVault()
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                teleport = TeleportOptions(warmupTicks = 30, settleTicks = 2),
                stash = StashOptions(minBaseOffset = 12.0, raidDetectRadius = 24.0, packShulkers = packShulkers),
            ),
            initialStash = stash,
            restock = RestockOptions(enabled = false),
        )
        val home = checkNotNull(stash.home)
        server.level.playerNamed("VaultRaider", Vec3(home.x + 16.0, 10.0, home.z.toDouble()))
        server.runFor(smp, 380)
        return server.stashedEnderChestValue() / totalValue
    }

    fun runMultiChestEvacuationWithRestock(): EvacRestockResult {
        val (server, stash, totalValue) = buildMultiChestVault()
        server.balance = 4000.0
        server.listings += listOf(
            Listing("shop-totem-hi", TestInventories.stack(Items.TOTEM_OF_UNDYING, 1), 900.0, ListingSource.SHOP),
            Listing("ah-totem-1", TestInventories.stack(Items.TOTEM_OF_UNDYING, 1), 400.0, ListingSource.AUCTION),
            Listing("ah-totem-2", TestInventories.stack(Items.TOTEM_OF_UNDYING, 1), 420.0, ListingSource.AUCTION),
            Listing("shop-pearls", TestInventories.stack(Items.ENDER_PEARL, 4), 250.0, ListingSource.SHOP),
            Listing("shop-gapples", TestInventories.stack(Items.GOLDEN_APPLE, 4), 300.0, ListingSource.SHOP),
            Listing("shop-coal", TestInventories.stack(Items.COAL, 16), 120.0, ListingSource.SHOP),
        )
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                teleport = TeleportOptions(warmupTicks = 30, settleTicks = 2),
                economy = EconomyOptions(reserveBalance = 500.0, shopMenu = MenuSpec(pageDelayTicks = 2)),
                stash = StashOptions(minBaseOffset = 12.0, raidDetectRadius = 24.0, packShulkers = true),
            ),
            initialStash = stash,
            restock = RestockOptions(
                enabled = true,
                minTotems = 2,
                minEnderPearls = 4,
                minGoldenApples = 4,
                minFood = 0,
                minFuel = 8,
                restockTools = false,
            ),
        )
        val home = checkNotNull(stash.home)
        server.level.playerNamed("VaultRaider", Vec3(home.x + 16.0, 10.0, home.z.toDouble()))
        server.runFor(smp, 520)
        return EvacRestockResult(
            retention = server.stashedEnderChestValue() / totalValue,
            shulkersSaved = smp.defenseMetrics.shulkersEvacuated,
            smp = smp,
            server = server,
        )
    }

    fun buildMultiChestVault(): Triple<MockSmpServer, StashState, Double> {
        val server = MockSmpServer(mode = Mode.ECONOMY, warmupDurationTicks = 30, combatTagDurationTicks = 80)
        val home = BlockPos(298, 10, 298)
        val chest1 = BlockPos(299, 10, 298)
        val chest2 = BlockPos(297, 10, 298)
        server.world.set(chest1.x, chest1.y, chest1.z, McBlocks.CHEST.defaultBlockState())
        server.world.set(chest2.x, chest2.y, chest2.z, McBlocks.CHEST.defaultBlockState())
        val c1 = Array(27) { McItemStack.EMPTY }
        for (i in 0 until 26) c1[i] = McItemStack(Items.DIAMOND.toMinecraft(), 64)
        c1[26] = McItemStack(Item.of("shulker_box").toMinecraft(), 1)
        server.chests[chest1] = c1
        val c2 = Array(27) { McItemStack.EMPTY }
        val shulkerLoot = List(16) { McItemStack(Items.DIAMOND.toMinecraft(), 64) }
        c2[0] = MockSmpRound3.filledShulker(shulkerLoot)
        c2[1] = MockSmpRound3.filledShulker(shulkerLoot)
        for (i in 2 until 8) c2[i] = McItemStack(Items.DIAMOND.toMinecraft(), 64)
        for (i in 8 until 23) c2[i] = McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1)
        server.chests[chest2] = c2
        val totalValue = c1.sumOf { if (it.isEmpty) 0.0 else server.itemValue(it.toAgent()) } +
            c2.sumOf { if (it.isEmpty) 0.0 else server.itemValue(it.toAgent()) }
        server.serverHome = home
        server.mcPlayer.snapTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0f, 0f)
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        server.giveItem(Items.COBBLESTONE, 16)
        server.giveItem(Items.CHEST, 1)
        return Triple(server, StashState(home = home, chest = chest1, isSealed = false), totalValue)
    }

    fun countCropBases(server: MockSmpServer, center: BlockPos): Int {
        var count = 0
        for (dx in -14..14) {
            for (dz in -14..14) {
                val state = server.world.getBlockState(center.offset(dx, 0, dz))
                if (state.`is`(Blocks.BAMBOO) || state.`is`(Blocks.SUGAR_CANE)) count++
            }
        }
        return count
    }

    fun growAllCropBases(server: MockSmpServer, center: BlockPos) {
        for (dx in -14..14) {
            for (dz in -14..14) {
                val pos = center.offset(dx, 0, dz)
                val state = server.world.getBlockState(pos)
                if (state.`is`(Blocks.BAMBOO)) {
                    server.world.set(pos.x, pos.y + 1, pos.z, McBlocks.BAMBOO.defaultBlockState())
                } else if (state.`is`(Blocks.SUGAR_CANE)) {
                    server.world.set(pos.x, pos.y + 1, pos.z, McBlocks.SUGAR_CANE.defaultBlockState())
                }
            }
        }
    }
}
