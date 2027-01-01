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
import net.ccbluex.agent.skills.games.smp.ArmorMaintenance
import net.ccbluex.agent.skills.games.smp.ChestMode
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmGrinder
import net.ccbluex.agent.skills.games.smp.KitRenewalOptions
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.MinecraftServer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.Items as AgentItems

/**
 * Round 8 live 26.4.1 client game-test verifications: real XP-bottle Mending armor repair, zero-drop chestplate <->
 * elytra hot-swap, and hopper-fed collection chest bulk packing into a carried shulker box.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound8MendingSwapAndShulkerBulkPack(agent: TestAgent) {
    verifyLiveXpBottleMendingAndChestSwap(agent)
    verifyLiveHopperChestShulkerBulkPack(agent)
}

private fun GameTestScope.verifyLiveXpBottleMendingAndChestSwap(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    moveTo(Vec3(0.5, -60.0, 0.5))
    onIntegratedServer("Failed to equip damaged Mending chestplate") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        val mending = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING)
        val chestplate = ItemStack(Items.DIAMOND_CHESTPLATE, 1).apply {
            enchant(mending, 1)
            damageValue = 350
        }
        player.inventory.add(chestplate)
        player.inventory.add(ItemStack(Items.ELYTRA, 1))
        player.inventory.add(ItemStack(Items.EXPERIENCE_BOTTLE, 16))
        player.inventoryMenu.broadcastChanges()
    }
    ticks(4)

    val senses = liveRound8Senses()
    val mended = agent.run(context, 400, "Failed live XP-bottle mending and chest swap") {
        check(ArmorMaintenance.swapChestTo(this, ChestMode.CHESTPLATE)) { "Expected initial chestplate equip" }
        waitTicks(4)
        val wornBefore = body.player.getItemBySlot(EquipmentSlot.CHEST)
        check(wornBefore.`is`(AgentItems.DIAMOND_CHESTPLATE)) { "Expected worn diamond_chestplate, got $wornBefore" }
        val damageBefore = wornBefore.damageValue
        check(damageBefore >= 300) { "Expected damaged chestplate, got damage=$damageBefore" }

        val result = ArmorMaintenance.mendArmorWithXpBottles(
            agent = this,
            senses = senses,
            kitOptions = KitRenewalOptions(mendWithXpBottles = true, mendTriggerRatio = 0.80, mendTargetRatio = 0.90),
            maxBottles = 12,
        )
        waitTicks(12)
        val damageAfter = body.player.getItemBySlot(EquipmentSlot.CHEST).damageValue
        check(result.bottlesThrown >= 1) { "Expected XP bottles thrown, got $result" }
        check(damageAfter < damageBefore) {
            "Expected real 26.4.1 Mending XP orbs to reduce damage ($damageBefore -> $damageAfter)"
        }

        // Hot-swap chestplate -> elytra and back with zero dropped armor
        check(ArmorMaintenance.swapChestTo(this, ChestMode.ELYTRA)) { "Expected chestplate -> elytra swap" }
        waitTicks(4)
        check(body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(AgentItems.ELYTRA)) { "Expected worn elytra" }
        check(body.player.inventory.countItem(AgentItems.DIAMOND_CHESTPLATE) == 1) { "Chestplate missing after swap" }

        check(ArmorMaintenance.swapChestTo(this, ChestMode.CHESTPLATE)) { "Expected elytra -> chestplate swap" }
        waitTicks(4)
        check(body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(AgentItems.DIAMOND_CHESTPLATE)) {
            "Expected chestplate back on chest"
        }
        check(body.player.inventory.countItem(AgentItems.ELYTRA) == 1) { "Elytra missing after swap back" }
        true
    }
    check(mended)
}

private fun GameTestScope.verifyLiveHopperChestShulkerBulkPack(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val chestPos = BlockPos(2, -60, 0)
    setBlock(chestPos, "minecraft:chest")
    setBlock(BlockPos(2, -59, 0), "minecraft:hopper")
    awaitServer("block 2 -60 0 minecraft:chest")
    awaitServer("block 2 -59 0 minecraft:hopper")
    onIntegratedServer("Failed to populate hopper collection chest") { server ->
        val chest = server.overworld().getBlockEntity(chestPos) as? ChestBlockEntity
            ?: error("Missing hopper collection chest")
        chest.setItem(0, ItemStack(Items.BONE, 64))
        chest.setItem(1, ItemStack(Items.GUNPOWDER, 64))
        chest.setItem(2, ItemStack(Items.BAMBOO, 64))
        chest.setChanged()
    }
    give("minecraft:shulker_box", 1)
    give("minecraft:iron_pickaxe", 1)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound8Senses()
    try {
        val packed = agent.run(context, 700, "Failed live hopper-chest shulker bulk packing") {
            val count = FarmGrinder.packChestToShulker(this, senses, AgentBlockPos(2, -60, 0))
            waitTicks(6)
            check(count >= 64) { "Expected >=64 bulk items packed into shulker box, got $count" }
            val inv = body.player.inventory
            val hasFilledShulker = (0 until Inventory.INVENTORY_SIZE).any { slot ->
                val stack = inv.getItem(slot)
                stack.item.id.endsWith("shulker_box") && stack.containerItems.isNotEmpty()
            }
            check(hasFilledShulker) { "Expected filled shulker_box carried after bulk pack" }
            count
        }
        check(packed >= 64)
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

private fun liveRound8Senses(): Senses = object : Senses {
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
