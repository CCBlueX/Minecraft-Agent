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
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.BrewOptions
import net.ccbluex.agent.skills.games.smp.BrewTarget
import net.ccbluex.agent.skills.games.smp.CombatBuffs
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.KitCrafting
import net.ccbluex.agent.skills.games.smp.KitRenewalOptions
import net.ccbluex.agent.skills.games.smp.KitThresholds
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.ShulkerLogistics
import net.ccbluex.agent.skills.games.smp.SmpBrewing
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.MinecraftServer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.component.ItemContainerContents
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems

/**
 * Round 9 live 26.4.1 client game-test verifications: real commodity shulker bulk unpacking & zero-loss shulker
 * recovery, self-sustaining firework rocket & golden apple crafting from sugar cane/gunpowder/gold nuggets, and live
 * brewing-stand fueling & Fire Resistance potion brewing.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound9ShulkerUnpackCraftingAndBrewing(agent: TestAgent) {
    verifyLiveCommodityShulkerUnpack(agent)
    verifyLiveCombatSupplyCrafting(agent)
    verifyLiveBrewingStandCycle(agent)
}

private fun GameTestScope.verifyLiveCommodityShulkerUnpack(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    moveTo(Vec3(0.5, -60.0, 0.5))
    onIntegratedServer("Failed to grant filled commodity shulker box") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        val shulker = ItemStack(Items.SHULKER_BOX, 1).apply {
            set(
                DataComponents.CONTAINER,
                ItemContainerContents.fromItems(
                    listOf(
                        ItemStack(Items.BONE, 64),
                        ItemStack(Items.GUNPOWDER, 64),
                    ),
                ),
            )
        }
        player.inventory.add(shulker)
        player.inventory.add(ItemStack(Items.IRON_PICKAXE, 1))
        player.inventoryMenu.broadcastChanges()
    }
    ticks(4)

    val senses = liveRound9Senses()
    val bone = Item.of("bone")
    val surgeEconomy = object : Economy {
        override val balance: Double = 1_000.0
        override val sellQuotes: List<SellQuote> = listOf(
            SellQuote(bone, 20.0, "mobs"),
            SellQuote(KitCrafting.GUNPOWDER, 25.0, "mobs"),
        )
        override fun sellMultiplier(category: String): Double = if (category == "mobs") 2.5 else 1.0
    }

    val result = agent.run(context, 700, "Failed live commodity shulker unpack and recovery") {
        val unpacked = ShulkerLogistics.unpackCommodityShulker(this, senses, surgeEconomy)
        waitTicks(6)
        check(unpacked.shulkersUnpacked == 1) { "Expected 1 unpacked shulker, got $unpacked" }
        check(unpacked.itemsUnpacked >= 128) { "Expected >=128 unpacked items, got $unpacked" }
        check(unpacked.shulkersRecovered == 1) { "Expected shulker box recovered back to inventory, got $unpacked" }
        val inv = body.player.inventory
        check(inv.countItem(bone) >= 64) { "Expected >=64 bones unpacked, got ${inv.countItem(bone)}" }
        check(inv.countItem(KitCrafting.GUNPOWDER) >= 64) { "Expected >=64 gunpowder unpacked" }
        val shulkersCarried = (0 until Inventory.INVENTORY_SIZE).count {
            inv.getItem(it).item.id.endsWith("shulker_box")
        }
        check(shulkersCarried == 1) { "Expected exactly 1 recovered shulker box, got $shulkersCarried" }
        unpacked
    }
    check(result.didWork)
}

private fun GameTestScope.verifyLiveCombatSupplyCrafting(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:crafting_table")
    awaitServer("block 2 -60 0 minecraft:crafting_table")
    give("minecraft:sugar_cane", 12)
    give("minecraft:gunpowder", 4)
    give("minecraft:apple", 1)
    give("minecraft:gold_nugget", 64)
    give("minecraft:gold_nugget", 8)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val kitOpts = KitRenewalOptions(
        enabled = true,
        thresholds = KitThresholds(
            minTotems = 0,
            minGoldenApples = 1,
            minEnderPearls = 0,
            minFireworkRockets = 12,
            minObsidian = 0,
            minFood = 0,
        ),
    )

    val crafted = agent.run(context, 700, "Failed live combat-supply crafting from cane, gunpowder and gold nuggets") {
        val res = KitCrafting.craftCombatSupplies(this, kitOpts)
        waitTicks(4)
        check(res.paperCrafted >= 6) { "Expected paper crafted from cane, got $res" }
        check(res.rocketsCrafted >= 12) { "Expected >=12 firework rockets crafted, got $res" }
        check(res.goldIngotsCrafted == 8) { "Expected 8 gold ingots crafted from nuggets, got $res" }
        check(res.goldenApplesCrafted == 1) { "Expected 1 golden apple crafted, got $res" }
        val inv = body.player.inventory
        check(inv.countItem(AgentItems.FIREWORK_ROCKET) >= 12) { "Missing crafted rockets in inventory" }
        check(inv.countItem(AgentItems.GOLDEN_APPLE) >= 1) { "Missing crafted golden apple in inventory" }
        res
    }
    check(crafted.didCraft)
}

private fun GameTestScope.verifyLiveBrewingStandCycle(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:brewing_stand")
    awaitServer("block 2 -60 0 minecraft:brewing_stand")
    onIntegratedServer("Failed to grant brewing reagents and awkward potions") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        player.inventory.add(ItemStack(Items.BLAZE_ROD, 1))
        player.inventory.add(ItemStack(Items.MAGMA_CREAM, 1))
        repeat(3) {
            player.inventory.add(PotionContents.createItemStack(Items.POTION, Potions.AWKWARD))
        }
        player.inventoryMenu.broadcastChanges()
    }
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound9Senses()
    val brewOpts = BrewOptions(
        enabled = true,
        minPerTarget = 1,
        preferSplash = false,
        preferExtended = false,
        preferStrong = false,
        targets = listOf(BrewTarget.FIRE_RESISTANCE),
    )

    try {
        val result = agent.run(context, 800, "Failed live 26.4.1 brewing-stand Fire Resistance batch") {
            check(SmpBrewing.canBrew(body.player, body.level, AgentBlockPos(0, -60, 0), brewOpts)) {
                "Expected SmpBrewing.canBrew to be true with blaze rod, magma cream and awkward potions"
            }
            val brewed = SmpBrewing.brewNextBatch(this, senses, AgentBlockPos(0, -60, 0), brewOpts)
            waitTicks(4)
            check(brewed.fuelLoaded >= 1) { "Expected brewing stand fueled with crafted blaze powder, got $brewed" }
            val fireResCarried = (0 until Inventory.INVENTORY_SIZE).count {
                CombatBuffs.isPotionWith(body.player.inventory.getItem(it), MobEffects.FIRE_RESISTANCE)
            }
            check(brewed.potionsBrewed == 3) {
                "Expected 3 Fire Resistance potions brewed, got $brewed (carriedFireRes=$fireResCarried)"
            }
            check(CombatBuffs.findFireResistanceSlot(body.player) != null) {
                "Expected Fire Resistance potion carried after brewing"
            }
            brewed
        }
        check(result.didBrew)
    } finally {
        fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
        fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

private fun GameTestScope.onIntegratedServer(label: String, action: (MinecraftServer) -> Unit) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val done = server.submit { action(server) }
    await(context, 100, label) { done.isDone }
    done.get()
}

private fun liveRound9Senses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(50.0, -60.0, 50.0)
    override val commands: Commands = Commands(utility = UtilityCommands(enderChest = "/ec"))
    override fun sendCommand(command: String) = Unit
}
