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
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.Stat
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.SimpleMenuProvider
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

private const val VOID_RESCUE = "VoidRescue"

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpCombat: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::washesACobwebAway,
    GameTestScope::cutsACobweb,
    GameTestScope::coversItselfFromACrystal,
    GameTestScope::leavesATrappedPortal,
    GameTestScope::stashesDiamondsBeforeAPortal,
    GameTestScope::fliesOutOfTheVoid,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.washesACobwebAway(agent: TestAgent) {
    clearArena()
    give("minecraft:water_bucket")
    escapeCobweb(agent, BlockPos(0, -60, 0))
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.cutsACobweb(agent: TestAgent) {
    clearArena()
    give("minecraft:shears")
    escapeCobweb(agent, BlockPos(2, -60, 0))
    awaitServer("block 2 -60 0 minecraft:air")
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.escapeCobweb(agent: TestAgent, web: BlockPos) {
    moveTo(Vec3.atBottomCenterOf(web))
    ticks(2)
    setBlock(web, "minecraft:cobweb")
    awaitServer("block ${web.x} ${web.y} ${web.z} minecraft:cobweb")
    playSmp(agent, smpConfig(), 400, "Did not get out of the cobweb") { it.count(Stat.TRAPS_ESCAPED) >= 1 }
    val isGone = context.fromClient { checkNotNull(it.level).getBlockState(web).block != Blocks.COBWEB }
    check(isGone) { "The cobweb at $web is still there" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.coversItselfFromACrystal(agent: TestAgent) {
    clearArena()
    setBlock(BlockPos(3, -61, 0), "minecraft:obsidian")
    run("summon minecraft:end_crystal 3.5 -60.0 0.5")
    awaitServer("block 3 -61 0 minecraft:obsidian")
    give("minecraft:obsidian", 4)
    ticks(6)

    val dangers = HashSet<String?>()
    val session = playSmp(agent, smpConfig(), 400, "Did not cover itself from the crystal") {
        if (it.phase == "Evading") dangers += it.goal
        it.count(Stat.BLAST_COVERS_PLACED) >= 1
    }
    check("END_CRYSTAL" in dangers) { "Fled from $dangers, not from the crystal" }
    check(session.count(Stat.HAZARDS_EVADED) >= 1) { "Counted no danger" }
    ticks(4)
    val covers = onServer("find the cover") { server ->
        BlockPos.betweenClosed(BlockPos(-10, -60, -10), BlockPos(2, -58, 10))
            .count { server.overworld().getBlockState(it).block == Blocks.OBSIDIAN }
    }
    check(covers >= 1) { "No obsidian stands between it and the crystal" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.leavesATrappedPortal(agent: TestAgent) {
    clearArena()
    run("effect clear $playerName")
    buildPortalCage()
    equip {
        inventory.setItem(0, PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE))
        inventory.setItem(1, ItemStack(Items.CHORUS_FRUIT, 4))
        inventory.setItem(9, ItemStack(Items.TOTEM_OF_UNDYING))
    }
    val hazards = HashSet<String>()
    playSmp(agent, smpConfig(), 700, "Did not leave the trapped portal") {
        if (it.phase == "EscapingPortal") hazards += it.goal.orEmpty()
        it.count(Stat.PORTAL_TRAPS_ESCAPED) >= 1
    }
    check(hazards.any { "LAVA_TRAP" in it }) { "Did not see the lava, only $hazards" }
    check(carried(Items.CHORUS_FRUIT) < 4) { "Ate no chorus fruit to leave the cage" }
    val isProtected = context.fromClient { checkNotNull(it.player).hasEffect(MobEffects.FIRE_RESISTANCE) }
    check(isProtected) { "Did not drink its fire resistance" }
    val offhand = context.fromClient { checkNotNull(it.player).offhandItem.item }
    check(offhand == Items.TOTEM_OF_UNDYING) { "Holds $offhand in its offhand, not the totem" }
    val position = context.playerPosition()
    check(position.x !in 0.0..2.0 || position.z !in 0.0..2.0) { "Still stands in the cage at $position" }
}

/**
 * @agent gemini-4-neon
 */
private fun GameTestScope.buildPortalCage() {
    fill(BlockPos(-1, -61, 2), BlockPos(2, -57, 2), "minecraft:obsidian")
    fill(BlockPos(0, -60, 2), BlockPos(1, -58, 2), "minecraft:nether_portal[axis=x]")
    fill(BlockPos(-1, -60, -1), BlockPos(2, -58, -1), "minecraft:obsidian")
    fill(BlockPos(-1, -60, 3), BlockPos(2, -58, 3), "minecraft:obsidian")
    fill(BlockPos(-1, -60, 0), BlockPos(-1, -58, 2), "minecraft:obsidian")
    fill(BlockPos(2, -60, 0), BlockPos(2, -58, 2), "minecraft:obsidian")
    fill(BlockPos(0, -58, 0), BlockPos(1, -58, 1), "minecraft:obsidian")
    setBlock(BlockPos(1, -61, 1), "minecraft:lava")
    awaitServer("block 0 -60 2 minecraft:nether_portal")
    awaitServer("block 1 -61 1 minecraft:lava")
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.stashesDiamondsBeforeAPortal(agent: TestAgent) {
    clearArena()
    fill(BlockPos(-1, -61, 3), BlockPos(2, -57, 3), "minecraft:obsidian")
    fill(BlockPos(0, -60, 3), BlockPos(1, -58, 3), "minecraft:nether_portal[axis=x]")
    awaitServer("block 0 -60 3 minecraft:nether_portal")
    give("minecraft:diamond", 8)
    ticks(4)

    val config = smpConfig("PrePortalStash")
        .withCommands(Commands(utility = UtilityCommands(enderChest = "/ec")))
    playSmp(agent, config, 400, "Did not stash the diamonds", commandSink = { if (it == "/ec") openEnderChest() }) {
        it.done("PrePortalStash") > 0
    }
    val stored = onServer("empty the ender chest") { server ->
        val chest = checkNotNull(server.playerList.getPlayerByName(playerName)).enderChestInventory
        chest.countItem(Items.DIAMOND).also { chest.clearContent() }
    }
    check(stored == 8) { "The ender chest holds $stored diamonds, not 8" }
    check(carried(Items.DIAMOND) == 0) { "Still carries ${carried(Items.DIAMOND)} diamonds" }
}

/**
 * What the command of a server would do.
 *
 * @agent claude-opus-5-6
 */
private fun GameTestScope.openEnderChest() {
    val server = checkNotNull(Minecraft.getInstance().singleplayerServer)
    server.execute {
        val player = checkNotNull(server.playerList.getPlayerByName(playerName))
        val menu = SimpleMenuProvider(
            { id, inventory, _ -> ChestMenu.threeRows(id, inventory, player.enderChestInventory) },
            Component.literal("Ender Chest"),
        )
        player.openMenu(menu)
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.fliesOutOfTheVoid(agent: TestAgent) {
    clearArena()
    fill(BlockPos(4, -64, 4), BlockPos(7, -61, 7), "minecraft:air")
    awaitServer("block 7 -64 7 minecraft:air")
    equip {
        setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE))
        inventory.add(ItemStack(Items.ELYTRA))
        inventory.add(ItemStack(Items.FIREWORK_ROCKET, 16))
    }
    try {
        var isDropped = false
        playSmp(agent, smpConfig(), 700, "Did not fly out of the void") {
            if (!isDropped) {
                check(it.phase != VOID_RESCUE) { "Took solid ground for the void" }
                if (it.ticks >= 20) {
                    dropIntoHole()
                    isDropped = true
                }
            }
            it.count(Stat.VOID_RESCUES) >= 1 && it.count(Stat.CHEST_SWAPS) >= 2
        }
        ticks(4)
        val chest = worn(agent, EquipmentSlot.CHEST).item.id
        check(chest == "minecraft:diamond_chestplate") { "Wears $chest again, not its chestplate" }
        check(carried(Items.ELYTRA) == 1) { "Lost its elytra" }
    } finally {
        fill(BlockPos(4, -64, 4), BlockPos(7, -64, 7), "minecraft:bedrock")
        run("tp $playerName 0.5 -60 0.5")
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.dropIntoHole() {
    val server = checkNotNull(Minecraft.getInstance().singleplayerServer)
    server.execute { checkNotNull(server.playerList.getPlayerByName(playerName)).teleportTo(6.0, -52.0, 6.0) }
}
