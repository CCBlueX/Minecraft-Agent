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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import java.io.File
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

internal val END_HOME = BlockPos(296, 10, 296)

/**
 * A server on which the bot stands at its [home] with [balance].
 *
 * @agent claude-opus-5-6
 */
internal fun homeServer(
    balance: Double = 1_000.0,
    env: SharedWorldEnv? = null,
    home: BlockPos = HOME,
    mode: Mode = Mode.ECONOMY,
): MockSmpServer = MockSmpServer(mode, balance, sharedEnv = env).livingAt(home).apply { mcPlayer.setOnGround(true) }

/**
 * A small End island around [END_HOME] with the void on every side.
 *
 * @agent claude-opus-5-6
 */
internal fun endIsland(name: String): SharedWorldEnv {
    val world = TestWorld().fill(286, 6, 286, 304, 9, 304, McBlocks.END_STONE.defaultBlockState())
    return SharedWorldEnv(world, TestLevel(world), HashMap(), name)
}

/**
 * Fast menus, no scans and nothing bought for the stock.
 *
 * @agent claude-opus-5-6
 */
internal fun quickOptions(
    reserve: Double = 200.0,
    minStash: Int = 99,
    exposure: ExposureLimits = ExposureLimits(),
    fairValue: FairValueOptions = FairValueOptions(),
): Options = Options(
    economy = quickEconomy().copy(
        reserveBalance = reserve,
        minProfit = 25.0,
        auctionCooldownTicks = 4,
        exposure = exposure,
        fairValue = fairValue,
    ),
    stash = StashOptions(minStashItems = minStash),
    farm = FarmOptions(dryKelp = false),
    restock = RestockOptions.NONE,
)

/**
 * A kit of which nothing is needed, to ask only for what a test is about.
 *
 * @agent claude-opus-5-6
 */
internal val EMPTY_KIT = KitOptions(
    minTotems = 0,
    minGoldenApples = 0,
    minEnderPearls = 0,
    minFireworkRockets = 0,
    minObsidian = 0,
    minFood = 0,
)

/**
 * @agent claude-opus-5-6
 */
internal val MockSmpServer.carried: List<ItemStack> get() = agent.body.player.inventory.stacks

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.worn(slot: EquipmentSlot): ItemStack = agent.body.player.getItemBySlot(slot)

/**
 * All cash that went to the shop and to other players.
 *
 * @agent claude-opus-5-6
 */
internal val MockSmpServer.spent: Double get() = shopSpent + flipSpent

/**
 * The shulker boxes the bot carries or has in its ender chest.
 *
 * @agent claude-opus-5-6
 */
internal val MockSmpServer.shulkerBoxes: Int
    get() = carried.count { it.isShulkerBox } + enderChest.count { it.toAgent().isShulkerBox }

/**
 * Puts on the armor of [items], each in its own slot, and an elytra in place of a chestplate.
 *
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.wear(vararg items: Item) {
    for (item in items) {
        val stack = McItemStack(item.toMinecraft(), 1)
        val slot = GearScore.armorSlot(stack.toAgent()) ?: EquipmentSlot.CHEST
        mcPlayer.setItemSlot(McEquipmentSlot.valueOf(slot.name), stack)
    }
}

/**
 * Drops the bot into the void next to the [endIsland].
 *
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.fallOffIsland(y: Double = 9.0) {
    mcPlayer.snapTo(306.5, y, 300.5, 0f, 0f)
    mcPlayer.setOnGround(false)
}

/**
 * @agent claude-opus-5-6
 */
internal val Smp.running: Session get() = checkNotNull(session) { "The bot does not play" }

/**
 * @agent claude-opus-5-6
 */
internal fun ledgerFile(file: File): SnapshotFile<PartyMarketLedger.Snapshot> =
    SnapshotFile(PartyMarketLedger.Snapshot::class.java, file)
