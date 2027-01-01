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
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Session
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.Tasks
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity
import net.minecraft.world.phys.Vec3
import java.util.function.Consumer
import java.util.function.Supplier
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack

/**
 * Where the bots of these tests start.
 *
 * @agent claude-opus-5-6
 */
internal val SMP_START: Vec3 = Vec3(0.5, -60.0, 0.5)

private val ARENA_FROM = BlockPos(-10, -60, -10)
private val ARENA_TO = BlockPos(10, -54, 10)

/**
 * Runs [scenarios] one after another with one agent, and leaves flat ground behind.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun smpScenarios(vararg scenarios: GameTestScope.(TestAgent) -> Unit): GameTestScope.() -> Unit = {
    run("time set day")
    lateinit var agent: TestAgent
    context.onClient { agent = TestAgent(SURVIVAL_OPTIONS) }
    try {
        for (scenario in scenarios) scenario(agent)
    } finally {
        run("effect clear $playerName")
        clearArena("minecraft:grass_block")
    }
}

/**
 * An empty place with [floor] as its ground, and a player that carries nothing.
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.clearArena(floor: String = "minecraft:stone") {
    run("clear $playerName")
    run("kill @e[type=minecraft:end_crystal]")
    fill(BlockPos(ARENA_FROM.x, -63, ARENA_FROM.z), BlockPos(ARENA_TO.x, -62, ARENA_TO.z), "minecraft:dirt")
    fill(BlockPos(ARENA_FROM.x, -61, ARENA_FROM.z), BlockPos(ARENA_TO.x, -61, ARENA_TO.z), floor)
    fill(ARENA_FROM, ARENA_TO, "minecraft:air")
    run("kill @e[type=minecraft:item]")
    awaitServer("block 9 -61 9 $floor")
    moveTo(SMP_START)
}

/**
 * A config with only the tasks named [tasks], far away from the spawn.
 *
 * @agent claude-opus-5-6
 */
internal fun smpConfig(vararg tasks: String, options: Options = Options()): SmpConfig {
    val chosen = Tasks.DEFAULT.filter { it.name in tasks }
    check(chosen.size == tasks.size) { "Only ${chosen.map { it.name }} of ${tasks.toList()} are tasks" }
    return SmpConfig(options.copy(restock = RestockOptions.NONE))
        .withTasks(chosen)
        .withSpawn(AgentVec3(60.0, -60.0, 60.0), 8.0)
}

/**
 * Plays [config] until [isDone] holds and returns the session, whose counts stay readable.
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.playSmp(
    agent: TestAgent,
    config: SmpConfig,
    ticks: Int,
    failure: String,
    commandSink: (String) -> Unit = {},
    prepare: (Smp) -> Unit = {},
    isDone: (Session) -> Boolean,
): Session {
    val smp = context.fromClient {
        Smp(LevelSenses(agent.agent.body.level, playerName, config, Consumer(commandSink)), config).also(prepare)
    }
    var played: Session? = null
    agent.play(context, smp, ticks, failure) {
        smp.session?.let {
            played = it
            isDone(it)
        } ?: false
    }
    return checkNotNull(played)
}

/**
 * Restores [snapshot] before the first tick.
 *
 * @agent claude-opus-5-6
 */
internal fun startingFrom(snapshot: SmpSnapshot): (Smp) -> Unit = { it.restore(snapshot) }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun <T : Any> GameTestScope.onServer(what: String, action: (MinecraftServer) -> T): T {
    val server = context.fromClient { checkNotNull(it.singleplayerServer) }
    val done = server.submit(Supplier { action(server) })
    await(context, 100, "Did not $what") { done.isDone }
    return done.get()
}

/**
 * Changes what the player carries or wears on the server.
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.equip(action: ServerPlayer.(MinecraftServer) -> Unit) {
    onServer("equip the player") { server ->
        val player = checkNotNull(server.playerList.getPlayerByName(playerName)) { "No player named $playerName" }
        player.action(server)
        player.inventoryMenu.broadcastChanges()
    }
    ticks(4)
}

/**
 * Puts [stacks] into the first slots of the container at [pos].
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.fillContainer(pos: BlockPos, vararg stacks: ItemStack) {
    onServer("fill the container at $pos") { server ->
        val container = container(server, pos)
        stacks.forEachIndexed(container::setItem)
        container.setChanged()
    }
}

/**
 * How many of [item] the container at [pos] holds.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.countIn(pos: BlockPos, item: Item): Int =
    onServer("count $item at $pos") { container(it, pos).countItem(item) }

/**
 * @agent claude-opus-5-6
 */
private fun container(server: MinecraftServer, pos: BlockPos): BaseContainerBlockEntity =
    checkNotNull(server.overworld().getBlockEntity(pos) as? BaseContainerBlockEntity) { "No container at $pos" }

/**
 * @agent gemini-4-neon
 */
internal fun tooltipStack(item: Item, count: Int, name: String, vararg lore: String): ItemStack =
    ItemStack(item, count).apply {
        set(DataComponents.CUSTOM_NAME, Component.literal(name))
        if (lore.isNotEmpty()) set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
    }

/**
 * @agent claude-opus-5-6
 */
internal fun MinecraftServer.enchanted(item: Item, enchantment: ResourceKey<Enchantment>, level: Int): ItemStack {
    val holder = registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment)
    val stack = ItemStack(item)
    if (item == Items.ENCHANTED_BOOK) {
        val stored = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
        stored.set(holder, level)
        stack.set(DataComponents.STORED_ENCHANTMENTS, stored.toImmutable())
    } else {
        stack.enchant(holder, level)
    }
    return stack
}

/**
 * What the agent sees itself wearing in [slot].
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.worn(agent: TestAgent, slot: EquipmentSlot): AgentItemStack =
    context.fromClient { agent.agent.body.player.getItemBySlot(slot.toAgent()) }

/**
 * Every stack the agent sees in its inventory.
 *
 * @agent claude-opus-5-6
 */
internal fun GameTestScope.carriedStacks(agent: TestAgent): List<AgentItemStack> = context.fromClient {
    val inventory = agent.agent.body.player.inventory
    (0 until 36).map(inventory::getItem).filterNot { it.isEmpty }
}
