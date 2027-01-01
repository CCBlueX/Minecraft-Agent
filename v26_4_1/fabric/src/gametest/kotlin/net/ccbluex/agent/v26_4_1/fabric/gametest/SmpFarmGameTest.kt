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
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmOptions
import net.ccbluex.agent.skills.games.smp.MarketCommands
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.Stat
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemContainerContents
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.world.item.Item as AgentItem

private val CHEST = BlockPos(2, -60, 0)
private val SMOKER = BlockPos(2, -58, 0)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpFarm: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::cutsCropsAboveTheirRoots,
    GameTestScope::plantsNewRows,
    GameTestScope::emptiesAndFuelsASmelter,
    GameTestScope::minesNetherOresAndChorus,
    GameTestScope::packsSpawnerDropsIntoAShulkerBox,
    GameTestScope::unpacksGoodsThatSellForMore,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.cutsCropsAboveTheirRoots(agent: TestAgent) {
    clearArena("minecraft:grass_block")
    fill(BlockPos(-5, -61, -3), BlockPos(-5, -61, -1), "minecraft:water")
    fill(BlockPos(-4, -61, -3), BlockPos(-4, -61, -1), "minecraft:sand")
    fill(BlockPos(-4, -60, -3), BlockPos(-4, -58, -1), "minecraft:sugar_cane")
    fill(BlockPos(4, -61, -3), BlockPos(4, -61, -1), "minecraft:dirt")
    fill(BlockPos(4, -60, -3), BlockPos(4, -58, -1), "minecraft:bamboo")
    awaitServer("block 4 -59 -1 minecraft:bamboo")
    awaitServer("block -4 -59 -1 minecraft:sugar_cane")
    moveTo(Vec3(0.5, -60.0, -2.0))

    val options = Options(farm = FarmOptions(range = 8.0, replantGaps = false, dryKelp = false))
    playSmp(agent, smpConfig("Farming", options = options), 1200, "Did not harvest six stalks") {
        it.done("Farming") >= 6
    }
    for (z in -3..-1) {
        awaitServer("block 4 -60 $z minecraft:bamboo")
        awaitServer("block 4 -59 $z minecraft:air")
        awaitServer("block -4 -60 $z minecraft:sugar_cane")
        awaitServer("block -4 -59 $z minecraft:air")
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.plantsNewRows(agent: TestAgent) {
    clearArena("minecraft:dirt")
    fill(BlockPos(-4, -61, -2), BlockPos(0, -61, -2), "minecraft:water")
    fill(BlockPos(-4, -61, -1), BlockPos(0, -61, -1), "minecraft:sand")
    setBlock(BlockPos(-4, -60, -1), "minecraft:sugar_cane")
    setBlock(BlockPos(3, -60, -1), "minecraft:bamboo")
    awaitServer("block -4 -60 -1 minecraft:sugar_cane")
    awaitServer("block 3 -60 -1 minecraft:bamboo")
    give("minecraft:sugar_cane", 4)
    give("minecraft:bamboo", 4)
    moveTo(Vec3(0.5, -60.0, 1.5))
    ticks(4)

    val options = Options(farm = FarmOptions(range = 8.0, expandFarm = true, expandReserve = 0))
    playSmp(agent, smpConfig("ExpandingFarm", options = options), 900, "Did not plant four stalks") {
        it.done("ExpandingFarm") >= 4
    }
    val cane = countBlocks(BlockPos(-4, -60, -1), BlockPos(0, -60, -1), Blocks.SUGAR_CANE)
    val bamboo = countBlocks(BlockPos(1, -60, -3), BlockPos(5, -60, 1), Blocks.BAMBOO, Blocks.BAMBOO_SAPLING)
    check(cane >= 2) { "The row of sugar cane has $cane stalks, not 2" }
    check(bamboo >= 2) { "The plot of bamboo has $bamboo stalks, not 2" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.emptiesAndFuelsASmelter(agent: TestAgent) {
    clearArena()
    setBlock(CHEST, "minecraft:chest")
    setBlock(BlockPos(2, -59, 0), "minecraft:hopper[facing=down]")
    setBlock(SMOKER, "minecraft:smoker")
    awaitServer("block 2 -58 0 minecraft:smoker")
    fillContainer(CHEST, ItemStack(Items.DRIED_KELP, 16))
    fillContainer(SMOKER, ItemStack(Items.KELP, 4), ItemStack.EMPTY, ItemStack(Items.DRIED_KELP, 4))
    give("minecraft:coal", 8)
    ticks(4)

    val options = Options(farm = FarmOptions(range = 6.0))
    playSmp(agent, smpConfig("ServicingSmelter", options = options), 800, "Did not service the smelter") {
        it.done("ServicingSmelter") >= 20
    }
    val kelp = carried(Items.DRIED_KELP)
    check(kelp >= 16) { "Carries $kelp dried kelp, not 16" }
    check(carried(Items.COAL) <= 4) { "Put only ${8 - carried(Items.COAL)} coal into the smoker, not 4" }
    check(countIn(SMOKER, Items.COAL) >= 1) { "The smoker has no fuel left" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.minesNetherOresAndChorus(agent: TestAgent) {
    clearArena("minecraft:netherrack")
    val quartz = BlockPos(2, -60, 0)
    val gold = BlockPos(2, -60, 1)
    val flower = BlockPos(-2, -59, 0)
    setBlock(quartz, "minecraft:nether_quartz_ore")
    setBlock(gold, "minecraft:nether_gold_ore")
    setBlock(BlockPos(-2, -61, 0), "minecraft:end_stone")
    setBlock(BlockPos(-2, -60, 0), "minecraft:chorus_plant[down=true,up=true]")
    setBlock(flower, "minecraft:chorus_flower")
    awaitServer("block 2 -60 1 minecraft:nether_gold_ore")
    awaitServer("block -2 -59 0 minecraft:chorus_flower")
    give("minecraft:iron_pickaxe")
    ticks(4)

    agent.run(context, 1100, "Did not mine the ores and the flower") {
        check(dig(quartz.toAgent(), forDrops = true)) { "Did not mine the quartz" }
        check(dig(gold.toAgent(), forDrops = true)) { "Did not mine the gold" }
        check(dig(flower.toAgent(), forDrops = false)) { "Did not cut the chorus flower" }
    }
    awaitServer("block 2 -60 0 minecraft:air")
    awaitServer("block 2 -60 1 minecraft:air")
    awaitServer("block -2 -59 0 minecraft:air")
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.packsSpawnerDropsIntoAShulkerBox(agent: TestAgent) {
    clearArena()
    setBlock(CHEST, "minecraft:chest")
    setBlock(BlockPos(2, -59, 0), "minecraft:hopper")
    setBlock(BlockPos(-3, -60, -3), "minecraft:spawner")
    awaitServer("block 2 -59 0 minecraft:hopper")
    awaitServer("block -3 -60 -3 minecraft:spawner")
    fillContainer(CHEST, ItemStack(Items.BONE, 64), ItemStack(Items.GUNPOWDER, 64), ItemStack(Items.BAMBOO, 64))
    give("minecraft:shulker_box")
    give("minecraft:iron_pickaxe")
    ticks(4)

    playSmp(agent, smpConfig("SpawnerGrinding"), 700, "Did not pack a stack of drops") {
        it.count(Stat.SHULKER_ITEMS_PACKED) >= 64
    }
    val boxes = carriedStacks(agent).filter { it.item.id.endsWith("shulker_box") }
    check(boxes.any { it.containerItems.isNotEmpty() }) { "Carries no filled shulker box: $boxes" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.unpacksGoodsThatSellForMore(agent: TestAgent) {
    clearArena()
    val goods = listOf(ItemStack(Items.BONE, 64), ItemStack(Items.GUNPOWDER, 64))
    equip {
        inventory.add(
            ItemStack(Items.SHULKER_BOX).apply {
                set(DataComponents.CONTAINER, ItemContainerContents.fromItems(goods))
            },
        )
        inventory.add(ItemStack(Items.IRON_PICKAXE))
    }
    val economy = object : Economy {
        override val balance: Double = 1_000.0
        override val sellQuotes: List<SellQuote> = listOf(
            SellQuote(AgentItem.of("bone"), 20.0, "mobs"),
            SellQuote(AgentItem.of("gunpowder"), 25.0, "mobs"),
        )

        override fun sellMultiplier(category: String): Double = if (category == "mobs") 2.5 else 1.0
    }
    val config = smpConfig("UnpackingShulker")
        .withCommands(Commands(market = MarketCommands(sell = "/sell")))
        .withEconomy(economy)
    playSmp(agent, config, 700, "Did not unpack the shulker box") { it.done("UnpackingShulker") == 1 }
    check(carried(Items.BONE) == 64) { "Carries ${carried(Items.BONE)} bones, not 64" }
    check(carried(Items.GUNPOWDER) == 64) { "Carries ${carried(Items.GUNPOWDER)} gunpowder, not 64" }
    val boxes = carried(Items.SHULKER_BOX)
    check(boxes == 1) { "Carries $boxes shulker boxes, not the one it placed" }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.countBlocks(from: BlockPos, to: BlockPos, vararg blocks: Block): Int =
    context.fromClient { client ->
        val level = checkNotNull(client.level)
        BlockPos.betweenClosed(from, to).count { level.getBlockState(it).block in blocks }
    }
