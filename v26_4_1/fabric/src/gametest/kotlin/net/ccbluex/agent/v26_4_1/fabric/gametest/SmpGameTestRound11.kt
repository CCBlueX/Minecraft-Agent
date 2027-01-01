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
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.EnchantingLoop
import net.ccbluex.agent.skills.games.smp.EnchantingOptions
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmithingOptions
import net.ccbluex.agent.skills.games.smp.SmithingUpgrade
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.games.smp.VillagerHall
import net.ccbluex.agent.skills.games.smp.VillagerOptions
import net.ccbluex.agent.skills.games.smp.VillagerRestockTracker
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
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.npc.villager.VillagerProfession
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.item.trading.ItemCost
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.item.trading.MerchantOffers
import net.minecraft.world.phys.Vec3
import java.util.Optional
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot

/**
 * Round 11 live 26.4.1 client game-test verifications: real Smithing Table diamond-to-Netherite upgrades on worn armor
 * and carried sword, live Enchanting Table lapis enchanting via `clickMenuButton`, and live Villager emerald-for-book
 * trading with [VillagerRestockTracker] backoff.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound11SmithingEnchantingAndVillager(agent: TestAgent) {
    verifyLiveSmithingNetheriteUpgrade(agent)
    verifyLiveEnchantingTableBootstrap(agent)
    verifyLiveVillagerEmeraldForBookTrade(agent)
}

private fun GameTestScope.verifyLiveSmithingNetheriteUpgrade(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:smithing_table")
    awaitServer("block 2 -60 0 minecraft:smithing_table")
    onIntegratedServer11("Failed to grant diamond kit and Netherite smithing supplies") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        val lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val chest = ItemStack(Items.DIAMOND_CHESTPLATE, 1).apply {
            enchant(lookup.getOrThrow(Enchantments.PROTECTION), 4)
        }
        player.setItemSlot(McEquipmentSlot.CHEST, chest)
        player.inventory.add(ItemStack(Items.DIAMOND_SWORD, 1))
        player.inventory.add(ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 2))
        player.inventory.add(ItemStack(Items.NETHERITE_INGOT, 2))
        player.inventoryMenu.broadcastChanges()
    }
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound11Senses()
    val opts = SmithingOptions(enabled = true, range = 6.0)
    val upgraded = agent.run(context, 900, "Failed live 26.4.1 Smithing Table Netherite upgrade") {
        val r1 = SmithingUpgrade.upgradeAtSmithingTable(this, senses, AgentBlockPos(0, -60, 0), opts)
        waitTicks(4)
        val r2 = SmithingUpgrade.upgradeAtSmithingTable(this, senses, AgentBlockPos(0, -60, 0), opts)
        waitTicks(4)
        val total = r1.itemsUpgraded + r2.itemsUpgraded
        check(total == 2) { "Expected 2 Netherite smithing upgrades, got r1=$r1 r2=$r2" }
        val wornChest = body.player.getItemBySlot(EquipmentSlot.CHEST)
        check(wornChest.item.id == "minecraft:netherite_chestplate") {
            "Expected worn netherite_chestplate re-equipped, got $wornChest"
        }
        check(wornChest.getEnchantmentLevel(Enchantment.of("protection")) == 4) {
            "Expected Protection IV preserved after Netherite smithing"
        }
        val hasNetheriteSword = (0 until Inventory.INVENTORY_SIZE).any {
            body.player.inventory.getItem(it).item.id == "minecraft:netherite_sword"
        }
        check(hasNetheriteSword) { "Expected netherite_sword in inventory after upgrade" }
        total
    }
    check(upgraded == 2)
}

private fun GameTestScope.verifyLiveEnchantingTableBootstrap(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:enchanting_table")
    // Ring of bookshelves 2 blocks away behind the table to guarantee high-tier enchantments
    for (dz in -2..2) {
        setBlock(BlockPos(4, -60, dz), "minecraft:bookshelf")
        setBlock(BlockPos(4, -59, dz), "minecraft:bookshelf")
    }
    awaitServer("block 2 -60 0 minecraft:enchanting_table")
    run("xp set $playerName 30 levels")
    give("minecraft:diamond_sword", 1)
    give("minecraft:lapis_lazuli", 16)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound11Senses()
    val opts = EnchantingOptions(enabled = true, range = 6.0, minLevel = 1, preferTopRow = true)
    val result = agent.run(context, 900, "Failed live 26.4.1 Enchanting Table lapis enchanting") {
        val res = EnchantingLoop.enchantAtTable(this, senses, AgentBlockPos(0, -60, 0), opts)
        waitTicks(4)
        check(res.itemsEnchanted == 1) { "Expected 1 sword enchanted via Enchanting Table, got $res" }
        val sword = (0 until Inventory.INVENTORY_SIZE)
            .map(body.player.inventory::getItem)
            .firstOrNull { it.item.id == "minecraft:diamond_sword" }
        check(sword != null && sword.enchantments.isNotEmpty()) {
            "Expected enchanted diamond_sword after table enchant, got $sword"
        }
        check(body.player.experienceLevel < 30) { "Expected XP spent, still at ${body.player.experienceLevel}" }
        res
    }
    check(result.didEnchant)
}

private fun GameTestScope.verifyLiveVillagerEmeraldForBookTrade(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val villagerId = spawnLiveMendingVillager()
    give("minecraft:stick", 16)
    give("minecraft:book", 1)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(6)

    val senses = liveRound11Senses()
    val tracker = VillagerRestockTracker()
    val opts = VillagerOptions(enabled = true, range = 6.0, maxTradesPerPass = 6, restockBackoffTicks = 1_200L)
    try {
        val result = agent.run(context, 900, "Failed live 26.4.1 villager emerald-for-book trading") {
            val first = VillagerHall.tradeWithHall(
                agent = this,
                senses = senses,
                center = AgentBlockPos(0, -60, 0),
                options = opts,
                nowTicks = 100L,
                restockTracker = tracker,
            )
            waitTicks(4)
            check(first.tradesExecuted >= 2) { "Expected >=2 live villager trades, got $first" }
            check(first.booksBought >= 1) { "Expected >=1 live Mending book bought, got $first" }
            val hasMendingBook = (0 until Inventory.INVENTORY_SIZE).any { slot ->
                val s = body.player.inventory.getItem(slot)
                s.`is`(VillagerHall.ENCHANTED_BOOK) && Enchantment.of("mending") in s.storedEnchantments
            }
            check(hasMendingBook) { "Expected Mending enchanted book in inventory after live trade" }
            check(tracker.isDepleted(villagerId, 110L)) { "Expected exhausted villager marked depleted in tracker" }
            val second = VillagerHall.tradeWithHall(
                agent = this,
                senses = senses,
                center = AgentBlockPos(0, -60, 0),
                options = opts,
                nowTicks = 120L,
                restockTracker = tracker,
            )
            check(second.villagersSkippedDepleted == 1) { "Expected depleted villager skipped on retry, got $second" }
            first
        }
        check(result.didTrade)
    } finally {
        onIntegratedServer11("Failed to clean up test villager") { server ->
            server.overworld().getEntity(villagerId)?.discard()
        }
        fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
        fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

private fun GameTestScope.spawnLiveMendingVillager(): Int {
    var villagerId = -1
    onIntegratedServer11("Failed to spawn live 26.4.1 trading villager") { server ->
        val level = server.overworld()
        val lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val mendingBook = ItemStack(Items.ENCHANTED_BOOK, 1).apply {
            val mut = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
            mut.set(lookup.getOrThrow(Enchantments.MENDING), 1)
            set(DataComponents.STORED_ENCHANTMENTS, mut.toImmutable())
        }
        val offers = MerchantOffers().apply {
            add(MerchantOffer(ItemCost(Items.STICK, 16), ItemStack(Items.EMERALD, 8), 1, 0, 0f))
            add(
                MerchantOffer(
                    ItemCost(Items.EMERALD, 8),
                    Optional.of(ItemCost(Items.BOOK, 1)),
                    mendingBook,
                    1,
                    0,
                    0f,
                ),
            )
        }
        val villager = Villager(EntityTypes.VILLAGER, level).apply {
            snapTo(2.5, -60.0, 0.5, 90f, 0f)
            isNoAi = true
            villagerData = villagerData
                .withProfession(server.registryAccess(), VillagerProfession.LIBRARIAN)
                .withLevel(2)
            setOffers(offers)
        }
        level.addFreshEntity(villager)
        villagerId = villager.id
    }
    return villagerId
}

private fun GameTestScope.onIntegratedServer11(label: String, action: (MinecraftServer) -> Unit) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val done = server.submit { action(server) }
    await(context, 100, label) { done.isDone }
    done.get()
}

private fun liveRound11Senses(): Senses = object : Senses {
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
