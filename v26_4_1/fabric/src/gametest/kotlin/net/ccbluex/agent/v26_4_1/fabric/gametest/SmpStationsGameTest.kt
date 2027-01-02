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
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ServerEvent
import net.ccbluex.agent.skills.games.smp.StationTask
import net.ccbluex.agent.skills.stations.Brewing
import net.ccbluex.agent.skills.stations.NetheriteCrafting
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.skills.stations.StasisChamber
import net.ccbluex.agent.skills.stations.Station
import net.ccbluex.agent.skills.stations.VillagerTrading
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.npc.villager.VillagerProfession
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.item.trading.ItemCost
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.item.trading.MerchantOffers
import java.util.Optional
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.world.entity.MobEffects as AgentMobEffects

/**
 * The stations that make and trade supplies.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpStations: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::brewsAwkwardPotions,
    GameTestScope::brewsFromGlassAndWart,
    GameTestScope::buysABookWithEarnedEmeralds,
    GameTestScope::craftsNetherite,
    GameTestScope::pullsATeammateOutWithAStasisChamber,
)

/**
 * Uses [station] near the start [times] times and returns how much it did in all.
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.useStation(
    agent: TestAgent,
    station: Station,
    ticks: Int,
    times: Int = 1,
): Int = agent.run(context, ticks, "${station.name} did not finish") {
    val center = AgentBlockPos(0, -60, 0)
    var done = 0
    repeat(times) {
        check(station.canUse(this, center)) { "${station.name} sees nothing to do after $done" }
        done += station.use(this, center) { false }
        waitTicks(4)
    }
    done
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.brewsAwkwardPotions(agent: TestAgent) {
    clearArena()
    setBlock(BlockPos(2, -60, 0), "minecraft:brewing_stand")
    awaitServer("block 2 -60 0 minecraft:brewing_stand")
    equip {
        inventory.add(ItemStack(Items.BLAZE_ROD))
        inventory.add(ItemStack(Items.MAGMA_CREAM))
        repeat(3) { inventory.add(PotionContents.createItemStack(Items.POTION, Potions.AWKWARD)) }
    }
    val brewed = useStation(agent, fireResistance(), 800)
    check(brewed == 3) { "Brewed $brewed potions, not 3" }
    check(carried(Items.BLAZE_ROD) == 0) { "Did not fuel the stand with its blaze rod" }
    checkPotions(agent)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.brewsFromGlassAndWart(agent: TestAgent) {
    clearArena()
    setBlock(BlockPos(-2, -60, 0), "minecraft:crafting_table")
    setBlock(BlockPos(2, -61, 0), "minecraft:water")
    setBlock(BlockPos(-2, -60, -2), "minecraft:brewing_stand")
    val farm = listOf(BlockPos(0, -60, 2), BlockPos(1, -60, 2))
    for (pos in farm) {
        setBlock(pos.below(), "minecraft:soul_sand")
        setBlock(pos, "minecraft:nether_wart[age=3]")
        awaitServer("block ${pos.x} ${pos.y} ${pos.z} minecraft:nether_wart[age=3]")
    }
    awaitServer("block 2 -61 0 minecraft:water")
    give("minecraft:glass", 6)
    give("minecraft:blaze_rod")
    give("minecraft:magma_cream")
    ticks(4)

    val brewed = useStation(agent, fireResistance(), 2400)
    check(brewed == 3) { "Brewed $brewed potions, not 3" }
    checkPotions(agent)
    check(carried(Items.GLASS) == 3) { "Used ${6 - carried(Items.GLASS)} glass for its bottles, not 3" }
    check(carried(Items.NETHER_WART) >= 1) { "Has no wart left over from its harvest" }
    for (pos in farm) awaitServer("block ${pos.x} ${pos.y} ${pos.z} minecraft:nether_wart")
}

/**
 * @agent claude-opus-5-6
 */
private fun fireResistance(): Brewing = Brewing(
    targets = listOf(AgentMobEffects.FIRE_RESISTANCE),
    minPerTarget = 1,
    preferSplash = false,
    preferExtended = false,
    preferStrong = false,
)

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.checkPotions(agent: TestAgent) {
    val potions = carriedStacks(agent).count { stack ->
        stack.potionEffects.orEmpty().any { it.effect == AgentMobEffects.FIRE_RESISTANCE }
    }
    check(potions == 3) { "Carries $potions potions of fire resistance, not 3" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.buysABookWithEarnedEmeralds(agent: TestAgent) {
    clearArena()
    val villager = onServer("spawn a villager", ::spawnLibrarian)
    give("minecraft:stick", 32)
    give("minecraft:book")
    ticks(6)
    try {
        val trades = VillagerTrading(range = 6.0, maxTradesPerPass = 6, restockBackoffTicks = 1_200)
        val done = useStation(agent, trades, 900)
        check(done >= 2) { "Made $done trades, not 2" }
        check(carriedStacks(agent).any { Enchantment.of("mending") in it.storedEnchantments }) {
            "Did not buy the book of Mending"
        }
        check(carried(Items.STICK) == 16) { "Sold ${32 - carried(Items.STICK)} sticks, not 16" }
        val isWorthAnotherVisit = context.fromClient { trades.canUse(agent.agent, AgentBlockPos(0, -60, 0)) }
        check(!isWorthAnotherVisit) { "Wants to visit the sold-out villager again" }
    } finally {
        onServer("remove the villager") { checkNotNull(it.overworld().getEntity(villager)).discard() }
    }
}

/**
 * A librarian that buys sticks once and sells a book of Mending once.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun spawnLibrarian(server: MinecraftServer): Int {
    val level = server.overworld()
    val mending = server.enchanted(Items.ENCHANTED_BOOK, Enchantments.MENDING, 1)
    val book = Optional.of(ItemCost(Items.BOOK, 1))
    val villager = Villager(EntityTypes.VILLAGER, level).apply {
        snapTo(2.5, -60.0, 0.5, 90f, 0f)
        isNoAi = true
        villagerData = villagerData
            .withProfession(server.registryAccess(), VillagerProfession.LIBRARIAN)
            .withLevel(2)
        setOffers(
            MerchantOffers().apply {
                add(MerchantOffer(ItemCost(Items.STICK, 16), ItemStack(Items.EMERALD, 8), 1, 0, 0f))
                add(MerchantOffer(ItemCost(Items.EMERALD, 8), book, mending, 1, 0, 0f))
            },
        )
    }
    level.addFreshEntity(villager)
    return villager.id
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.craftsNetherite(agent: TestAgent) {
    clearArena()
    setBlock(BlockPos(2, -60, 0), "minecraft:crafting_table")
    awaitServer("block 2 -60 0 minecraft:crafting_table")
    give("minecraft:netherite_upgrade_smithing_template")
    give("minecraft:diamond", 7)
    give("minecraft:netherrack")
    give("minecraft:netherite_scrap", 4)
    give("minecraft:gold_ingot", 4)
    ticks(4)

    val crafted = useStation(agent, NetheriteCrafting(targetTemplates = 2, targetIngots = 1), 900)
    check(crafted == 2) { "Crafted $crafted items, not an ingot and a template" }
    val templates = carried(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE)
    check(templates == 2) { "Carries $templates templates, not 2" }
    check(carried(Items.NETHERITE_INGOT) == 1) { "Carries ${carried(Items.NETHERITE_INGOT)} ingots, not 1" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.pullsATeammateOutWithAStasisChamber(agent: TestAgent) {
    clearArena()
    val trapdoor = BlockPos(2, -60, 0)
    setBlock(trapdoor, "minecraft:oak_trapdoor[open=true]")
    awaitServer("block 2 -60 0 minecraft:oak_trapdoor[open=true]")
    val config = smpConfig()
        .withParty(PartyOptions(Role.WATCHER, trustedTeammates = setOf("LiveAlly")))
        .withTasks(listOf(StationTask(Stasis(listOf(StasisChamber("LiveAlly", trapdoor.toAgent()))))))
    playSmp(
        agent,
        config,
        600,
        "Did not close the trapdoor",
        prepare = { it.onServerEvent(ServerEvent.CallForHelp("pull me out", "LiveAlly")) },
    ) { it.done("Stasis") == 1 }
    awaitServer("block 2 -60 0 minecraft:oak_trapdoor[open=false]")
}
