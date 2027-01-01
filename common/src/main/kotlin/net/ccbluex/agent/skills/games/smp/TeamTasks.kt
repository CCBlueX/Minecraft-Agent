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

import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.farm.farm
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.EnumSet

private val SHARED_GOODS = GOODS - Items.COBBLESTONE

private class Supply(val items: Set<Item>, val wanted: Int, val kept: Int)

private val PartyOptions.supplies: List<Supply>
    get() = listOf(
        Supply(setOf(Items.TOTEM_OF_UNDYING), sharedTotems, kept = 1),
        Supply(setOf(Items.ENDER_PEARL), sharedEnderPearls, kept = 2),
        Supply(setOf(Items.COAL, Items.CHARCOAL, Items.COAL_BLOCK), sharedFuel, kept = 4),
    ).filter { it.wanted > 0 }

private val Session.openTeamChest: BlockPos?
    get() = bases.teamChest?.takeIf { agent.body.level.getBlockState(it).`is`(Blocks.CHEST) }

private fun Session.carried(supply: Supply): Int = supply.items.sumOf(::carried)

/**
 * Keeps the totems, pearls and fuel in the team's chest that everyone takes from.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val stockTeam = task(
    "StockingTeam",
    retryTicks = 30,
    roles = EnumSet.of(Role.TRADER),
    canUse = { openTeamChest != null && config.party.supplies.any { carried(it) > it.kept } },
) {
    val stocked = agent.atContainer(openTeamChest ?: return@task 0, abort) { menu ->
        config.party.supplies.sumOf { supply ->
            agent.depositStacks(menu, abort) { slot ->
                val missing = supply.wanted - menu.slots
                    .filter { !it.isPlayerInventory && it.item.item in supply.items }
                    .sumOf { it.item.count }
                val spare = carried(supply) - supply.kept
                slot.item.item in supply.items && missing > 0 && spare >= minOf(slot.item.count, missing)
            }
        }
    }
    team.isChestStocked = stocked == 0
    stocked
}

private val Session.seedReserve: Int
    get() = if (!isResting(EXPAND_FARM) && canExpandFarm()) options.farm.expandReserve else 0

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val depositSurplus = task(
    "DepositingSurplus",
    retryTicks = 30,
    roles = EnumSet.of(Role.FARMER),
    canUse = {
        openTeamChest != null && trader.carriedGoods().filterKeys { it in SHARED_GOODS }.values
            .sumOf { (it - seedReserve).coerceAtLeast(0) } >= 8
    },
) {
    val reserve = seedReserve
    val moved = agent.atContainer(openTeamChest ?: return@task 0, abort) { menu ->
        agent.depositStacks(menu, abort) {
            it.item.item in SHARED_GOODS && carried(it.item.item) - it.item.count >= reserve
        }
    }
    bases.stashed(moved)
    moved
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val pullSurplus = task(
    "PullingSurplus",
    retryTicks = 30,
    roles = EnumSet.of(Role.TRADER),
    canUse = { openTeamChest != null && agent.body.player.inventory.freeSlots > 4 && trader.bestSale() == null },
) {
    agent.atContainer(openTeamChest ?: return@task 0, abort) { menu ->
        agent.withdrawStacks(menu, abort, keepFree = 1) { it.item.item in SHARED_GOODS }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val patrol = task("Patrolling", roles = EnumSet.of(Role.WATCHER), canUse = { true }) {
    team.nextWaypoint()?.let { agent.goTo(Vec3.atBottomCenterOf(it), 1.5) }
    waitTicks(10)
    1
}
