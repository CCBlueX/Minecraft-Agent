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
import net.ccbluex.agent.skills.games.smp.Combat
import net.ccbluex.agent.skills.games.smp.CombatDecision
import net.ccbluex.agent.skills.games.smp.HazardKind
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.MenuOutcome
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
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems

/**
 * Round 4 live 26.4.1 client game-test verifications: foot-level blast-cover obsidian placement against a live
 * `EndCrystal` entity plus 3-trip 192-item partial buy-order container transfer under a single-free-slot constraint.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveBlastCoverAndMultiTripTransfer(agent: TestAgent) {
    verifyLiveEndCrystalBlastCover(agent)
    verifyLiveMultiTripContainerTransfer(agent)
}

private fun GameTestScope.verifyLiveEndCrystalBlastCover(agent: TestAgent) {
    run("clear $playerName")
    run("kill @e[type=minecraft:end_crystal]")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(3, -61, 0), "minecraft:obsidian")
    run("summon minecraft:end_crystal 3.5 -60.0 0.5")
    awaitServer("block 3 -61 0 minecraft:obsidian")
    give("minecraft:obsidian", 4)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(6)

    val senses = liveRound4Senses()
    try {
        val placed = agent.run(context, 400, "Failed live EndCrystal blast-cover placement") {
            val decision = Combat.assess(this, senses, Options(), attacker = null)
            check(decision is CombatDecision.EvadeHazard && decision.hazard == HazardKind.END_CRYSTAL) {
                "Expected END_CRYSTAL EvadeHazard, got $decision"
            }
            check(decision.coverPos != null) { "Expected non-null blast coverPos for exposed crystal" }
            Combat.placeBlastCover(agent = this, senses = senses, hazardOrigin = decision.origin, maxTicks = 40)
        }
        val coverPos = checkNotNull(placed) { "placeBlastCover returned null against live EndCrystal" }
        check(coverPos == AgentBlockPos(1, -60, 0)) { "Expected cover at (1, -60, 0), placed at $coverPos" }
        awaitServer("block ${coverPos.x} ${coverPos.y} ${coverPos.z} minecraft:obsidian")
    } finally {
        run("kill @e[type=minecraft:end_crystal]")
        fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    }
}

private fun GameTestScope.verifyLiveMultiTripContainerTransfer(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val sourcePos = BlockPos(2, -60, 0)
    val deliveryPos = BlockPos(-2, -60, 0)
    setBlock(sourcePos, "minecraft:chest")
    setBlock(deliveryPos, "minecraft:chest")
    awaitServer("block 2 -60 0 minecraft:chest")
    awaitServer("block -2 -60 0 minecraft:chest")
    populateSupplyChest(sourcePos, stacks = 3)
    fillPlayerInventoryExceptOneSlot()
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val order = BuyOrder("live-partial-192", AgentItems.BAMBOO_BLOCK, unitPrice = 240.0, remaining = 192)
    val book = AuctionBook()
    book.trackOrder(order)

    val trips = agent.run(context, 1200, "Failed live multi-trip 192-item container transfer") {
        var tripCount = 0
        while (book.remainingFor(order) > 0 && tripCount < 5) {
            val batch = book.nextTripQuantity(order, carryCapacity = 64)
            check(batch > 0) { "Expected positive trip batch" }
            val openedSource = useBlock(AgentBlockPos(2, -60, 0)) { body.containerMenu != null }
            check(openedSource) { "Could not open source chest on trip ${tripCount + 1}" }
            val pulled = withdrawFromMenu(
                openCommand = Runnable {},
                items = ItemMatch.of(AgentItems.BAMBOO_BLOCK),
                maxCount = batch,
            )
            check(pulled is MenuOutcome.Succeeded && pulled.itemsMoved == batch) {
                "Withdraw failed on trip ${tripCount + 1}: $pulled"
            }
            waitTicks(2)
            val openedDelivery = useBlock(AgentBlockPos(-2, -60, 0)) { body.containerMenu != null }
            check(openedDelivery) { "Could not open delivery chest on trip ${tripCount + 1}" }
            val deposited = depositToMenu(
                openCommand = Runnable {},
                items = ItemMatch.of(AgentItems.BAMBOO_BLOCK),
                maxCount = batch,
            )
            check(deposited is MenuOutcome.Succeeded && deposited.itemsMoved == batch) {
                "Deposit failed on trip ${tripCount + 1}: $deposited"
            }
            book.recordOrderDelivery(order, deposited.itemsMoved)
            tripCount++
            waitTicks(2)
        }
        tripCount
    }
    check(trips == 3) { "Expected 3 trips of 64 for 192 items, got $trips" }
    check(book.remainingFor(order) == 0) { "Expected order 100% filled, remaining=${book.remainingFor(order)}" }
    check(carried(Items.BAMBOO_BLOCK) == 0) { "Expected 0 stranded bamboo blocks in inventory" }
    val deliveredTotal = countChestItems(deliveryPos, Items.BAMBOO_BLOCK)
    check(deliveredTotal == 192) { "Expected 192 bamboo blocks in delivery chest, got $deliveredTotal" }
}

private fun GameTestScope.populateSupplyChest(chestPos: BlockPos, stacks: Int) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val chest = checkNotNull(server.overworld().getBlockEntity(chestPos) as? ChestBlockEntity)
        for (i in 0 until stacks) chest.setItem(i, ItemStack(Items.BAMBOO_BLOCK, 64))
        chest.setChanged()
    }
    await(context, 100, "Failed to populate supply chest") { task.isDone }
    task.get()
}

private fun GameTestScope.fillPlayerInventoryExceptOneSlot() {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit {
        val player = checkNotNull(server.playerList.getPlayerByName(playerName))
        for (slot in 1 until 36) player.inventory.setItem(slot, ItemStack(Items.STICK, 1))
        player.inventory.setItem(0, ItemStack.EMPTY)
        player.inventoryMenu.broadcastChanges()
    }
    await(context, 100, "Failed to constrain player inventory to 1 free slot") { task.isDone }
    task.get()
}

private fun GameTestScope.countChestItems(chestPos: BlockPos, item: Item): Int {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val task = server.submit<Int> {
        val chest = checkNotNull(server.overworld().getBlockEntity(chestPos) as? ChestBlockEntity)
        (0 until chest.containerSize).sumOf { idx ->
            val stack = chest.getItem(idx)
            if (stack.`is`(item)) stack.count else 0
        }
    }
    await(context, 100, "Failed to count delivery chest items") { task.isDone }
    return task.get()
}

private fun liveRound4Senses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(0.5, -60.0, 20.5)
    override fun sendCommand(command: String) = Unit
}
