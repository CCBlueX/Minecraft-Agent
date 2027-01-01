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

import com.mojang.authlib.GameProfile
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.level.GameType
import java.util.UUID
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.boss.enderdragon.EndCrystal as McEndCrystal
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Scenario builders and helpers for [SmpRound4ScenariosTest].
 *
 * @agent gemini-4-neon
 */
internal object SmpRound4Fixtures {

    data class AuctionRun(
        val revenue: Double,
        val perMin: Double,
        val smp: Smp,
        val server: MockSmpServer,
    )

    data class CoopTeam(
        val farmer: MockSmpServer,
        val farmerSmp: Smp,
        val trader: MockSmpServer,
        val traderSmp: Smp,
        val watcher: MockSmpServer,
        val watcherSmp: Smp,
        val sharedChest: BlockPos,
        val home: BlockPos,
    ) {
        fun tickAll(steps: Int) {
            if (farmer.agent.game !== farmerSmp) farmer.agent.game = farmerSmp
            if (trader.agent.game !== traderSmp) trader.agent.game = traderSmp
            if (watcher.agent.game !== watcherSmp) watcher.agent.game = watcherSmp
            repeat(steps) {
                farmer.tick()
                trader.tick()
                watcher.tick()
            }
        }
    }

    fun runAuctionLifecycleBenchmark(enableRepricing: Boolean): AuctionRun {
        val server = setupAuctionServer()
        val smp = buildAuctionSmp(server, enableRepricing)
        server.runFor(smp, 8)
        server.listings += Listing(
            id = "rival-undercut",
            stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 64),
            price = 6400.0,
            source = ListingSource.AUCTION,
            seller = "RivalTwo",
        )
        for (tick in 0 until 100) {
            server.runFor(smp, 1)
            if (enableRepricing && smp.auctionMetrics.salesCompleted >= 2 && smp.auctionMetrics.activeSlots == 1) {
                break
            }
        }
        server.listings += Listing(
            id = "rival-crash",
            stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 64),
            price = 3600.0,
            source = ListingSource.AUCTION,
            seller = "DumpSeller",
        )
        server.runFor(smp, 60)
        val totalRev = server.auctionRevenue + server.sellRevenue
        val perMin = totalRev / (server.ticksElapsed / 1200.0)
        return AuctionRun(totalRev, perMin, smp, server)
    }

    private fun setupAuctionServer(): MockSmpServer = MockSmpServer(
        mode = Mode.ECONOMY,
        startingBalance = 3000.0,
    ).apply {
        serverHome = BlockPos(300, 10, 300)
        mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        multipliers["blocks"] = 1.0
        multipliers["crops"] = 1.0
        round4.instantAuctionSell = false
        round4.ownAuctionBuyDelayTicks = 12
        sellQuotes += listOf(
            SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks"),
            SellQuote(Items.SUGAR_CANE, 5.0, "crops"),
            SellQuote(Items.PAPER, 14.0, "default"),
        )
        listings += Listing(
            id = "rival-initial",
            stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 64),
            price = 8000.0,
            source = ListingSource.AUCTION,
            seller = "RivalOne",
        )
        for (slot in 0 until 3) {
            mcPlayer.inventory.setItem(slot, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64))
        }
    }

    private fun buildAuctionSmp(server: MockSmpServer, enableRepricing: Boolean): Smp {
        val effectiveSenses = if (enableRepricing) {
            server.senses
        } else {
            object : Senses by server.senses {
                override val commands: Commands = server.senses.commands.copy(
                    market = server.senses.commands.market.copy(
                        auction = null,
                        auctionManage = null,
                        postOrder = null,
                    ),
                )
            }
        }
        val auctionOpts = AuctionOptions(
            maxSlots = 1,
            listingTtlTicks = 800L,
            repriceCooldownTicks = 6,
            minOrderPostMargin = 0.25,
            maxPostedOrders = 1,
        )
        return Smp(
            smpSenses = effectiveSenses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(
                    reserveBalance = 500.0,
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
                    shopMenu = MenuSpec(pageDelayTicks = 1),
                    orderMenu = MenuSpec(pageDelayTicks = 1),
                    live = LiveMarketOptions(scanIntervalTicks = 0, auctionCooldownTicks = 6, auction = auctionOpts),
                ),
                farm = FarmOptions(dryKelp = false),
            ),
            restock = RestockOptions(enabled = false),
        )
    }

    fun buildPartialOrderMultiTripScenario(): Triple<MockSmpServer, Smp, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1000.0)
        val home = BlockPos(300, 10, 300)
        val chest = BlockPos(301, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(chest.x, chest.y, chest.z, McBlocks.CHEST.defaultBlockState())
        val chestSlots = Array(27) { McItemStack.EMPTY }
        for (i in 0 until 3) chestSlots[i] = McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64)
        server.chests[chest] = chestSlots
        for (slot in 1 until Inventory.INVENTORY_SIZE) {
            server.mcPlayer.inventory.setItem(slot, McItemStack(Items.STICK.toMinecraft(), 1))
        }
        server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 100.0, "blocks")
        server.multipliers["blocks"] = 1.0
        server.buyOrders += BuyOrder("ord-bulk-192", Items.DRIED_KELP_BLOCK, unitPrice = 240.0, remaining = 192)
        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                mode = Mode.ECONOMY,
                economy = EconomyOptions(
                    orderMenu = MenuSpec(pageDelayTicks = 1),
                    sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
                    live = LiveMarketOptions(scanIntervalTicks = 0),
                ),
                farm = FarmOptions(dryKelp = false),
            ),
            initialStash = StashState(home = home, chest = chest, isSealed = false),
            restock = RestockOptions(enabled = false),
        )
        return Triple(server, smp, chest)
    }

    fun spawnEndCrystal(server: MockSmpServer, x: Double, y: Double, z: Double): McEndCrystal {
        val crystal = McEndCrystal(server.level, x, y, z)
        server.level.add(crystal)
        return crystal
    }

    fun spawnBlockingOpponent(server: MockSmpServer, name: String, pos: Vec3): McPlayer {
        var shielding = true
        val enemy = object : McPlayer(server.level, GameProfile(UUID.randomUUID(), name)) {
            override fun gameMode(): GameType = GameType.SURVIVAL
            override fun isBlocking(): Boolean = shielding
            override fun isUsingItem(): Boolean = shielding
            override fun getUseItem(): McItemStack = if (shielding) offhandItem else McItemStack.EMPTY
            override fun stopUsingItem() {
                shielding = false
            }
        }
        enemy.snapTo(pos.toMinecraft(), 0f, 0f)
        enemy.setOnGround(true)
        enemy.setItemSlot(McEquipmentSlot.HEAD, McItemStack(Items.IRON_HELMET.toMinecraft()))
        enemy.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.IRON_CHESTPLATE.toMinecraft()))
        enemy.setItemSlot(McEquipmentSlot.MAINHAND, McItemStack(Items.IRON_SWORD.toMinecraft()))
        enemy.setItemSlot(McEquipmentSlot.OFFHAND, McItemStack(Items.SHIELD.toMinecraft()))
        server.level.add(enemy)
        server.opponents += name
        return enemy
    }

    fun buildCoopThreeBotTeam(): CoopTeam {
        val home = BlockPos(300, 10, 300)
        val chestPos = BlockPos(300, 10, 300)
        val (world, level, sharedChests) = buildCoopWorld(home, chestPos)
        val names = setOf("CoopFarmer", "CoopTrader", "CoopWatcher")
        val farmer = makeCoopBot(
            env = SharedWorldEnv(world, level, sharedChests, "CoopFarmer"),
            home = home,
            teamNames = names,
            spawn = Vec3(303.5, 10.0, 301.0),
            evacLanding = BlockPos(560, 10, 560),
        )
        val trader = makeCoopBot(
            env = SharedWorldEnv(world, level, sharedChests, "CoopTrader"),
            home = home,
            teamNames = names,
            spawn = Vec3(299.5, 10.0, 300.5),
            evacLanding = BlockPos(560, 10, 580),
        )
        val watcher = makeCoopBot(
            env = SharedWorldEnv(world, level, sharedChests, "CoopWatcher"),
            home = home,
            teamNames = names,
            spawn = Vec3(304.5, 10.0, 296.5),
            evacLanding = BlockPos(580, 10, 560),
        )
        val bots = listOf(farmer, trader, watcher)
        for (bot in bots) {
            bot.round4.onTeamChat = { msg ->
                for (peer in bots) if (peer !== bot) peer.round3.emitChat(bot.playerName, msg)
            }
        }
        configureTraderMarket(trader)
        val stash = StashState(home = home, chest = chestPos, isSealed = false)
        val baseOpts = coopBaseOptions()
        return CoopTeam(
            farmer = farmer,
            farmerSmp = coopRoleSmp(farmer, baseOpts, stash, Role.FARMER, names, chestPos),
            trader = trader,
            traderSmp = coopRoleSmp(trader, baseOpts, stash, Role.TRADER, names, chestPos),
            watcher = watcher,
            watcherSmp = coopRoleSmp(watcher, baseOpts, stash, Role.WATCHER, names, chestPos),
            sharedChest = chestPos,
            home = home,
        )
    }

    private fun buildCoopWorld(
        home: BlockPos,
        chestPos: BlockPos,
    ): Triple<TestWorld, TestLevel, HashMap<BlockPos, Array<McItemStack>>> {
        val world = buildMockSmpTerrain(home, BlockPos(560, 10, 560))
        val level = TestLevel(world)
        val sharedChests = HashMap<BlockPos, Array<McItemStack>>()
        world.set(chestPos.x, chestPos.y, chestPos.z, McBlocks.CHEST.defaultBlockState())
        sharedChests[chestPos] = Array(27) { McItemStack.EMPTY }
        for (dx in 3..12) {
            world.set(300 + dx, 9, 300, McBlocks.DIRT.defaultBlockState())
            world.set(300 + dx, 10, 300, McBlocks.BAMBOO.defaultBlockState())
            world.set(300 + dx, 11, 300, McBlocks.BAMBOO.defaultBlockState())
            world.set(300 + dx, 12, 300, McBlocks.BAMBOO.defaultBlockState())
            world.set(300 + dx, 13, 300, McBlocks.BAMBOO.defaultBlockState())
            world.set(300 + dx, 9, 302, McBlocks.SAND.defaultBlockState())
            world.set(300 + dx, 9, 303, McBlocks.WATER.defaultBlockState())
            world.set(300 + dx, 10, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            world.set(300 + dx, 11, 302, McBlocks.SUGAR_CANE.defaultBlockState())
            world.set(300 + dx, 12, 302, McBlocks.SUGAR_CANE.defaultBlockState())
        }
        return Triple(world, level, sharedChests)
    }

    private fun coopBaseOptions(): Options = Options(
        mode = Mode.COOP,
        teleport = TeleportOptions(warmupTicks = 20, settleTicks = 2),
        economy = EconomyOptions(
            reserveBalance = 400.0,
            sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
            shopMenu = MenuSpec(pageDelayTicks = 1),
            orderMenu = MenuSpec(pageDelayTicks = 1),
            live = LiveMarketOptions(scanIntervalTicks = 0),
        ),
        stash = StashOptions(minBaseOffset = 12.0, raidDetectRadius = 20.0, packShulkers = false),
        farm = FarmOptions(range = 12.0, replantGaps = false, dryKelp = false, expandFarm = true, expandReserve = 2),
    )

    private fun coopRoleSmp(
        server: MockSmpServer,
        baseOpts: Options,
        stash: StashState,
        role: Role,
        names: Set<String>,
        chestPos: BlockPos,
    ): Smp = Smp(
        smpSenses = server.senses,
        options = baseOpts,
        initialStash = stash,
        restock = RestockOptions(enabled = false),
        party = PartyOptions(
            role = role,
            trustedTeammates = names,
            sharedChest = chestPos,
            patrolRadius = 8.0,
            tpaExpiryTicks = 40L,
            sharedConsumables = SharedConsumableTargets(minTotems = 2, minEnderPearls = 4, minFuel = 8),
        ),
    )

    private fun makeCoopBot(
        env: SharedWorldEnv,
        home: BlockPos,
        teamNames: Set<String>,
        spawn: Vec3,
        evacLanding: BlockPos,
    ): MockSmpServer = MockSmpServer(
        mode = Mode.COOP,
        startingBalance = 3500.0,
        warmupDurationTicks = 20,
        evacLanding = evacLanding,
        sharedEnv = env,
    ).apply {
        serverHome = home
        teammates += teamNames
        mcPlayer.snapTo(spawn.x, spawn.y, spawn.z, 0f, 0f)
        giveItem(Items.DIAMOND_PICKAXE, 1)
        giveItem(Items.COBBLESTONE, 16)
        giveItem(Items.CHEST, 1)
    }

    private fun configureTraderMarket(trader: MockSmpServer) {
        trader.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 20.0, "crops"),
            SellQuote(Items.SUGAR_CANE, 25.0, "crops"),
        )
        trader.buyOrders += listOf(
            BuyOrder("coop-ord-bamboo", Items.BAMBOO, unitPrice = 45.0, remaining = 128),
            BuyOrder("coop-ord-cane", Items.SUGAR_CANE, unitPrice = 55.0, remaining = 128),
        )
        trader.listings += listOf(
            Listing("shop-totem", TestInventories.stack(Items.TOTEM_OF_UNDYING, 1), 300.0, ListingSource.SHOP),
            Listing("shop-pearls", TestInventories.stack(Items.ENDER_PEARL, 4), 200.0, ListingSource.SHOP),
            Listing("shop-coal", TestInventories.stack(Items.COAL, 16), 100.0, ListingSource.SHOP),
        )
    }
}
