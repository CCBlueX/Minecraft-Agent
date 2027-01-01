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
import net.ccbluex.agent.skills.games.smp.AnvilOptions
import net.ccbluex.agent.skills.games.smp.AnvilUpgrade
import net.ccbluex.agent.skills.games.smp.BrewSupply
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpBrewing
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.server.MinecraftServer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot

/**
 * Round 10 live 26.4.1 client game-test verifications: real water-bottle crafting and filling at a water source block,
 * ripe Nether wart harvesting & replanting on soul sand, and real Anvil book-to-sword & worn-armor enchanting using
 * live XP levels.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound10SupplyWartAndAnvil(agent: TestAgent) {
    verifyLiveWaterBottleFillAndNetherWartReplant(agent)
    verifyLiveAnvilEnchanting(agent)
}

private fun GameTestScope.verifyLiveWaterBottleFillAndNetherWartReplant(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(-2, -60, 0), "minecraft:crafting_table")
    setBlock(BlockPos(2, -61, 0), "minecraft:water")
    setBlock(BlockPos(0, -61, 2), "minecraft:soul_sand")
    setBlock(BlockPos(1, -61, 2), "minecraft:soul_sand")
    setBlock(BlockPos(0, -60, 2), "minecraft:nether_wart[age=3]")
    setBlock(BlockPos(1, -60, 2), "minecraft:nether_wart[age=3]")
    awaitServer("block 2 -61 0 minecraft:water")
    awaitServer("block 0 -60 2 minecraft:nether_wart[age=3]")
    awaitServer("block 1 -60 2 minecraft:nether_wart[age=3]")
    give("minecraft:glass", 6)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound10Senses()
    val result = agent.run(context, 900, "Failed live 26.4.1 water bottle fill & Nether wart harvest/replant") {
        val fillRes = BrewSupply.fillWaterBottles(
            agent = this,
            center = AgentBlockPos(0, -60, 0),
            maxBottles = 3,
            range = 6.0,
        )
        waitTicks(4)
        check(fillRes.bottlesCrafted >= 3) { "Expected >=3 glass bottles crafted from glass, got $fillRes" }
        check(fillRes.bottlesFilled >= 3) { "Expected >=3 water bottles filled at water source, got $fillRes" }
        val waterPotions = (0 until Inventory.INVENTORY_SIZE).count { slot ->
            val s = body.player.inventory.getItem(slot)
            !s.isEmpty && s.`is`(SmpBrewing.POTION_ITEM) && s.potionEffects.isNullOrEmpty()
        }
        check(waterPotions >= 3) { "Expected >=3 water potions in inventory, got $waterPotions" }

        val wartRes = BrewSupply.harvestAndReplantNetherWart(
            agent = this,
            senses = senses,
            center = AgentBlockPos(0, -60, 2),
            range = 6.0,
            maxBlocks = 2,
        )
        waitTicks(4)
        check(wartRes.wartHarvested == 2) { "Expected 2 ripe Nether wart harvested, got $wartRes" }
        check(wartRes.wartReplanted == 2) { "Expected 2 Nether wart replanted on soul sand, got $wartRes" }
        check(body.player.inventory.countItem(AgentItems.NETHER_WART) >= 1) {
            "Expected net harvested Nether wart carried after replanting"
        }
        wartRes
    }
    check(result.didWork)
    awaitServer("block 0 -60 2 minecraft:nether_wart")
    awaitServer("block 1 -60 2 minecraft:nether_wart")
}

private fun GameTestScope.verifyLiveAnvilEnchanting(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:anvil")
    awaitServer("block 2 -60 0 minecraft:anvil")
    run("xp set $playerName 20 levels")
    grantAnvilKit()
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound10Senses()
    val anvilOpts = AnvilOptions(enabled = true, range = 6.0, maxLevelCost = 20)
    try {
        val totalApplied = agent.run(context, 900, "Failed live 26.4.1 Anvil book-to-sword & worn-armor enchanting") {
            val r1 = AnvilUpgrade.upgradeAtAnvil(this, senses, AgentBlockPos(0, -60, 0), anvilOpts)
            waitTicks(4)
            val r2 = AnvilUpgrade.upgradeAtAnvil(this, senses, AgentBlockPos(0, -60, 0), anvilOpts)
            waitTicks(4)
            val applied = r1.booksApplied + r2.booksApplied
            check(applied == 2) { "Expected 2 enchanted books applied via Anvil, got r1=$r1 r2=$r2" }
            val wornChest = body.player.getItemBySlot(EquipmentSlot.CHEST)
            check(wornChest.`is`(AgentItems.DIAMOND_CHESTPLATE)) { "Expected chestplate re-equipped, got $wornChest" }
            check(wornChest.getEnchantmentLevel(Enchantment.of("protection")) == 4) { "Expected Protection IV" }
            val sword = (0 until Inventory.INVENTORY_SIZE)
                .map(body.player.inventory::getItem)
                .firstOrNull { it.`is`(AgentItems.DIAMOND_SWORD) }
            check(sword != null && sword.getEnchantmentLevel(Enchantment.of("sharpness")) == 5) {
                "Expected Sharpness V on diamond sword, got $sword"
            }
            check(body.player.experienceLevel < 20) { "Expected XP spent, still at ${body.player.experienceLevel}" }
            applied
        }
        check(totalApplied == 2)
    } finally {
        fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
        fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

private fun GameTestScope.grantAnvilKit() {
    onIntegratedServer10("Failed to grant sword, armor and enchanted books") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        val lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val sharpBook = ItemStack(Items.ENCHANTED_BOOK, 1).apply {
            val mut = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
            mut.set(lookup.getOrThrow(Enchantments.SHARPNESS), 5)
            set(DataComponents.STORED_ENCHANTMENTS, mut.toImmutable())
        }
        val protBook = ItemStack(Items.ENCHANTED_BOOK, 1).apply {
            val mut = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
            mut.set(lookup.getOrThrow(Enchantments.PROTECTION), 4)
            set(DataComponents.STORED_ENCHANTMENTS, mut.toImmutable())
        }
        player.setItemSlot(McEquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE, 1))
        player.inventory.add(ItemStack(Items.DIAMOND_SWORD, 1))
        player.inventory.add(sharpBook)
        player.inventory.add(protBook)
        player.inventoryMenu.broadcastChanges()
    }
}

private fun GameTestScope.onIntegratedServer10(label: String, action: (MinecraftServer) -> Unit) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val done = server.submit { action(server) }
    await(context, 100, label) { done.isDone }
    done.get()
}

private fun liveRound10Senses(): Senses = object : Senses {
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
