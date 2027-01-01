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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmOptions
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpFarm
import net.ccbluex.agent.skills.games.smp.Stash
import net.ccbluex.agent.skills.games.smp.StashOptions
import net.ccbluex.agent.skills.games.smp.TeleportCommands
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.skills.market.depositToMenu
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems

/**
 * Verifies SMP production skills in a live 26.4.1 world: scanning real chest-entity item names and lore with
 * [MenuScanner] and [PriceParser], withdrawing and depositing container stacks via [MenuDriver], harvesting bamboo and
 * sugar-cane rows while preserving base stalks, and digging a sealed underground stash room with a chest.
 *
 * @agent gemini-4-neon
 */
internal val smp: GameTestScope.() -> Unit = {
    run("clear $playerName")
    run("time set day")
    fill(BlockPos(-10, -60, -10), BlockPos(10, -54, 10), "minecraft:air")
    fill(BlockPos(-10, -63, -10), BlockPos(10, -62, 10), "minecraft:dirt")
    fill(BlockPos(-10, -61, -10), BlockPos(10, -61, 10), "minecraft:grass_block")
    lateinit var agent: TestAgent
    context.onClient { agent = TestAgent(SURVIVAL_OPTIONS) }
    try {
        verifyLiveChestScanningAndDriver(agent)
        verifyStalkPreservingHarvest(agent)
        verifyLiveTrapEscapeAndFarmExpansion(agent)
        verifyLiveBlastCoverAndMultiTripTransfer(agent)
        verifyLiveRound5ResilienceAndSustainment(agent)
        verifyLiveRound6MultiDimensionAndArbitrage(agent)
        verifyLiveRound7CheckpointsHarvestAndVoidSafety(agent)
        verifyLiveRound8MendingSwapAndShulkerBulkPack(agent)
        verifyLiveRound9ShulkerUnpackCraftingAndBrewing(agent)
        verifyLiveRound10SupplyWartAndAnvil(agent)
        verifyLiveRound11SmithingEnchantingAndVillager(agent)
        verifyLiveRound12GrindstoneNetheriteAndStasis(agent)
        verifyConcealedVaultSetup(agent)
    } finally {
        run("tp $playerName 0.5 -60 0.5")
        fill(BlockPos(-10, -63, -10), BlockPos(10, -62, 10), "minecraft:dirt")
        fill(BlockPos(-10, -61, -10), BlockPos(10, -61, 10), "minecraft:grass_block")
        fill(BlockPos(-10, -60, -10), BlockPos(10, -54, 10), "minecraft:air")
    }
}

private fun GameTestScope.verifyLiveChestScanningAndDriver(agent: TestAgent) {
    val chestPos = BlockPos(2, -60, 0)
    setBlock(chestPos, "minecraft:chest")
    awaitServer("block 2 -60 0 minecraft:chest")
    populateMarketChest(chestPos)
    give("minecraft:bamboo", 16)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    agent.run(context, 600, "Failed live chest menu scan and MenuDriver flow") {
        val opened = useBlock(AgentBlockPos(2, -60, 0)) { body.containerMenu != null }
        check(opened) { "Could not open market chest" }
        waitTicks(4)
        val menu = checkNotNull(body.containerMenu) { "Container menu closed before scan" }
        val listings = MenuScanner.readListings(menu, ListingSource.AUCTION)
        check(
            listings.any {
                it.stack.`is`(AgentItems.DRIED_KELP_BLOCK) && it.price == 1_200.0 && it.seller == "MerchantOne"
            },
        ) { "Unexpected scanned listings: $listings" }
        check(listings.none { it.stack.`is`(AgentItems.ARROW) || it.stack.`is`(AgentItems.SUGAR_CANE) }) {
            "Expected nav arrow and sell-only cane excluded from listings: $listings"
        }
        val orders = MenuScanner.readBuyOrders(menu)
        check(orders.any { it.unitPrice == 260.0 && it.remaining == 64 && it.buyer == "BuilderX" }) {
            "Unexpected scanned buy orders: $orders"
        }
        val quotes = MenuScanner.readShopQuotes(menu, category = "crops")
        check(quotes.any { it.item == AgentItems.SUGAR_CANE && it.unitPrice == 25.0 }) {
            "Unexpected scanned shop quotes: $quotes"
        }
        val sugarSlot = menu.slots.first { !it.isPlayerInventory && it.item.`is`(AgentItems.SUGAR_CANE) }
        check(PriceParser.parseTooltip(sugarSlot.item).multiplier == 2.4) { "Failed to parse 2.4x multiplier" }

        val withdrawn = withdrawFromMenu(
            openCommand = Runnable {},
            items = ItemMatch.of(AgentItems.DRIED_KELP_BLOCK),
            maxCount = 16,
        )
        check(withdrawn is MenuOutcome.Succeeded && withdrawn.itemsMoved == 16) {
            "Withdraw via MenuDriver failed: $withdrawn"
        }
        waitTicks(2)
        val reopened = useBlock(AgentBlockPos(2, -60, 0)) { body.containerMenu != null }
        check(reopened) { "Could not reopen chest for deposit" }
        val deposited = depositToMenu(
            openCommand = Runnable {},
            items = ItemMatch.of(AgentItems.BAMBOO),
            maxCount = 16,
        )
        check(deposited is MenuOutcome.Succeeded && deposited.itemsMoved == 16) {
            "Deposit via MenuDriver failed: $deposited"
        }
    }
    val kelpHeld = carried(Items.DRIED_KELP_BLOCK)
    check(kelpHeld == 16) { "Expected 16 withdrawn kelp blocks, got $kelpHeld" }
    awaitServer("items block 2 -60 0 container.* minecraft:bamboo")
}

private fun GameTestScope.verifyStalkPreservingHarvest(agent: TestAgent) {
    setBlock(BlockPos(2, -60, 0), "minecraft:air")
    fill(BlockPos(-5, -61, -3), BlockPos(-5, -61, -1), "minecraft:water")
    fill(BlockPos(-4, -61, -3), BlockPos(-4, -61, -1), "minecraft:sand")
    fill(BlockPos(-4, -60, -3), BlockPos(-4, -58, -1), "minecraft:sugar_cane")
    fill(BlockPos(4, -61, -3), BlockPos(4, -61, -1), "minecraft:dirt")
    fill(BlockPos(4, -60, -3), BlockPos(4, -58, -1), "minecraft:bamboo")
    awaitServer("block 4 -59 -1 minecraft:bamboo")
    awaitServer("block -4 -59 -1 minecraft:sugar_cane")
    moveTo(Vec3(0.5, -60.0, -2.0))

    val harvested = agent.run(context, 1200, "Failed to harvest cash-crop rows") {
        SmpFarm.harvestAndReplant(
            agent = this,
            center = AgentBlockPos(0, -60, -2),
            options = FarmOptions(range = 8.0, replantGaps = false, dryKelp = false),
        )
    }
    check(harvested >= 6) { "Expected at least 6 stalks harvested, got $harvested" }
    for (z in -3..-1) {
        awaitServer("block 4 -60 $z minecraft:bamboo")
        awaitServer("block 4 -59 $z minecraft:air")
        awaitServer("block -4 -60 $z minecraft:sugar_cane")
        awaitServer("block -4 -59 $z minecraft:air")
    }
}

private fun GameTestScope.verifyConcealedVaultSetup(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    give("minecraft:iron_shovel")
    give("minecraft:cobblestone", 16)
    give("minecraft:chest")
    moveTo(Vec3(0.5, -60.0, 2.5))
    ticks(4)

    val sentCommands = ArrayList<String>()
    var savedHome: AgentBlockPos? = null
    val senses = object : Senses {
        override val state: RoundState = RoundState.PLAYING
        override val countdownSeconds: Int? = null
        override val matchSeconds: Int = 0
        override fun isOpponent(entity: Entity): Boolean = false
        override fun isTeammate(entity: Entity): Boolean = false
        override val isSpectator: Boolean = false
        override val ownSpawn: AgentVec3 = AgentVec3(0.5, -60.0, 20.5)
        override fun sendCommand(command: String) {
            sentCommands += command
        }
        override fun onHomeSet(pos: AgentBlockPos) {
            savedHome = pos
        }
        override val commands: Commands = Commands(
            teleport = TeleportCommands(setHome = "/sethome vault", confirmSetHomeTwice = true),
        )
    }
    val built = agent.run(context, 1200, "Did not build sealed underground vault") {
        Stash.buildHiddenBase(
            agent = this,
            senses = senses,
            landing = AgentBlockPos(0, -60, 16),
            options = Options(stash = StashOptions(minBaseOffset = 12.0)),
        )
    }
    val stash = checkNotNull(built) { "buildHiddenBase returned null" }
    val home = checkNotNull(stash.home) { "Vault home was null" }
    val chest = checkNotNull(stash.chest) { "Vault chest was not placed: $stash" }
    check(stash.isSealed) { "Vault was not sealed overhead" }
    check(home.y <= -63) { "Vault floor at y=${home.y}, expected <= -63" }
    check(savedHome == home) { "Expected saved home $home, got $savedHome" }
    check(sentCommands.count { it == "/sethome vault" } == 2) { "Expected double-confirm /sethome, got $sentCommands" }
    awaitServer("block ${chest.x} ${chest.y} ${chest.z} minecraft:chest")
    val roofSealed = context.fromClient { mc ->
        val level = checkNotNull(mc.level)
        val roof = BlockPos(home.x, home.y + 2, home.z)
        level.getBlockState(roof).isFaceSturdy(level, roof, Direction.DOWN)
    }
    check(roofSealed) { "Vault roof at ${home.above(2)} is not sealed" }
}

private fun GameTestScope.populateMarketChest(chestPos: BlockPos) {
    val integratedServer = context.fromClient { checkNotNull(it.singleplayerServer) }
    val populated = integratedServer.submit {
        val level = integratedServer.overworld()
        val chest = checkNotNull(level.getBlockEntity(chestPos) as? ChestBlockEntity) {
            "Expected ChestBlockEntity at $chestPos"
        }
        chest.setItem(
            0,
            tooltipStack(
                Items.DRIED_KELP_BLOCK,
                16,
                "§x§5§5§F§F§5§5Dried Kelp Bundle",
                listOf("§aPrice: §f$1.2K", "§7Seller: §eMerchantOne"),
            ),
        )
        chest.setItem(
            1,
            tooltipStack(
                Items.BAMBOO_BLOCK,
                1,
                "§bBamboo Buy Order",
                listOf("§aEach: §f$260", "§7Delivered: §e32/96", "§7Buyer: §fBuilderX"),
            ),
        )
        chest.setItem(
            2,
            tooltipStack(
                Items.SUGAR_CANE,
                1,
                "§aSugar Cane",
                listOf("§eSell: §f$25 each", "§bMultiplier: §a2.4x"),
            ),
        )
        chest.setItem(26, tooltipStack(Items.ARROW, 1, "§eNext Page", emptyList()))
        chest.setChanged()
    }
    await(context, 100, "Failed to populate market chest") { populated.isDone }
    populated.get()
    awaitServer("items block ${chestPos.x} ${chestPos.y} ${chestPos.z} container.0 minecraft:dried_kelp_block")
}

private fun tooltipStack(
    item: Item,
    count: Int,
    name: String,
    lore: List<String>,
): ItemStack = ItemStack(item, count).apply {
    set(DataComponents.CUSTOM_NAME, Component.literal(name))
    if (lore.isNotEmpty()) set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
}
