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
import net.ccbluex.agent.skills.games.smp.GrindstoneLoop
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions
import net.ccbluex.agent.skills.games.smp.NetheriteCrafting
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmithingUpgrade
import net.ccbluex.agent.skills.games.smp.StasisChamber
import net.ccbluex.agent.skills.games.smp.StasisRescue
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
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
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3

/**
 * Round 12 live 26.4.1 client game-test verifications: real Grindstone disenchanting with XP orb absorption while
 * protecting Mending keepers, real 3x3 Crafting Table Netherite upgrade template duplication (`1 -> 2`) + Netherite
 * ingot crafting, and real stasis-chamber trapdoor trigger closing an open oak trapdoor.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound12GrindstoneNetheriteAndStasis(agent: TestAgent) {
    verifyLiveGrindstoneXpRecycling(agent)
    verifyLiveNetheriteTemplateDuplicationAndIngot(agent)
    verifyLiveStasisTrapdoorTrigger(agent)
}

private fun GameTestScope.verifyLiveGrindstoneXpRecycling(agent: TestAgent) {
    run("clear $playerName")
    run("xp set $playerName 0 levels")
    run("xp set $playerName 0 points")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:grindstone")
    awaitServer("block 2 -60 0 minecraft:grindstone")
    grantGrindstoneTestGear()
    moveTo(Vec3(1.2, -60.0, 0.5))
    ticks(4)

    val senses = liveRound12Senses()
    val opts = GrindstoneOptions(enabled = true, range = 6.0)
    val res = agent.run(context, 900, "Failed live 26.4.1 Grindstone disenchanting + XP recycling") {
        val out = GrindstoneLoop.disenchantTrash(this, senses, AgentBlockPos(1, -60, 0), opts)
        waitTicks(18)
        check(out.itemsDisenchanted == 3) { "Expected 3 trash swords disenchanted, got $out" }
        check(out.blanksRecovered == 3) { "Expected 3 blank iron swords recovered, got $out" }
        check(body.player.experienceLevel >= 1) {
            "Expected XP level gain from live Grindstone orbs, level=${body.player.experienceLevel}"
        }
        val keeper = (0 until Inventory.INVENTORY_SIZE)
            .map(body.player.inventory::getItem)
            .firstOrNull { it.item.id == "minecraft:diamond_chestplate" }
        check(keeper != null && keeper.getEnchantmentLevel(Enchantment.of("mending")) == 1) {
            "Expected keeper Mending chestplate preserved untouched, got $keeper"
        }
        out
    }
    check(res.didDisenchant)
}

private fun GameTestScope.grantGrindstoneTestGear() {
    onIntegratedServer12("Failed to grant Grindstone test gear") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "Missing test player" }
        val lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val keeper = ItemStack(Items.DIAMOND_CHESTPLATE, 1).apply {
            enchant(lookup.getOrThrow(Enchantments.MENDING), 1)
        }
        val trash1 = ItemStack(Items.IRON_SWORD, 1).apply {
            enchant(lookup.getOrThrow(Enchantments.SMITE), 4)
        }
        val trash2 = ItemStack(Items.IRON_SWORD, 1).apply {
            enchant(lookup.getOrThrow(Enchantments.BANE_OF_ARTHROPODS), 4)
        }
        val trash3 = ItemStack(Items.IRON_SWORD, 1).apply {
            enchant(lookup.getOrThrow(Enchantments.KNOCKBACK), 2)
        }
        player.inventory.add(keeper)
        player.inventory.add(trash1)
        player.inventory.add(trash2)
        player.inventory.add(trash3)
        player.inventoryMenu.broadcastChanges()
    }
}

private fun GameTestScope.verifyLiveNetheriteTemplateDuplicationAndIngot(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:crafting_table")
    awaitServer("block 2 -60 0 minecraft:crafting_table")
    give("minecraft:netherite_upgrade_smithing_template", 1)
    give("minecraft:diamond", 7)
    give("minecraft:netherrack", 1)
    give("minecraft:netherite_scrap", 4)
    give("minecraft:gold_ingot", 4)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val opts = NetheriteCraftOptions(enabled = true, targetTemplates = 2, targetIngots = 1)
    val res = agent.run(context, 900, "Failed live 26.4.1 Netherite ingot + template duplication crafting") {
        val out = NetheriteCrafting.craftNetheriteSupplies(this, opts)
        waitTicks(4)
        check(out.ingotsCrafted == 1) { "Expected 1 Netherite ingot crafted, got $out" }
        check(out.templatesDuplicated == 1) { "Expected 1 template duplicated (1->2), got $out" }
        val templates = body.player.inventory.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE)
        val ingots = body.player.inventory.countItem(SmithingUpgrade.NETHERITE_INGOT)
        check(templates == 2) { "Expected 2 Netherite templates after duplication, got $templates" }
        check(ingots == 1) { "Expected 1 Netherite ingot after crafting, got $ingots" }
        out
    }
    check(res.didCraft)
}

private fun GameTestScope.verifyLiveStasisTrapdoorTrigger(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    setBlock(BlockPos(2, -60, 0), "minecraft:oak_trapdoor[open=true]")
    awaitServer("block 2 -60 0 minecraft:oak_trapdoor[open=true]")
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val chamber = StasisChamber("LiveAlly", AgentBlockPos(2, -60, 0))
    try {
        val res = agent.run(context, 600, "Failed live 26.4.1 Stasis chamber trapdoor toggle") {
            val out = StasisRescue.triggerChamber(this, chamber)
            waitTicks(4)
            check(out.triggered) { "Expected stasis trapdoor closed cleanly, got $out" }
            val state = body.level.getBlockState(AgentBlockPos(2, -60, 0))
            check(state.getOptionalValue(BlockStateProperties.OPEN) == false) {
                "Expected oak_trapdoor open=false after trigger, got $state"
            }
            out
        }
        check(res.triggered)
    } finally {
        fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
        fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

private fun GameTestScope.onIntegratedServer12(label: String, action: (MinecraftServer) -> Unit) {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val done = server.submit { action(server) }
    await(context, 100, label) { done.isDone }
    done.get()
}

private fun liveRound12Senses(): Senses = object : Senses {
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
