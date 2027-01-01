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

import net.ccbluex.agent.ExperimentalAgentApi

/**
 * What the bot does without a host's own tasks.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public object Tasks {
    internal const val EVACUATE = "Evacuating"
    internal const val RENEW_KIT = "RenewingKit"

    /**
     * Its tasks, the most urgent one first.
     */
    @JvmField
    public val DEFAULT: List<Task> = listOf(
        evacuate,
        retreatHome,
        bankHearts,
        leaveSpawn,
        recoverGrave,
        buildBase,
        renewKit,
        packKitShulker,
        stashBeforePortal,
        stockTeam,
        unpackShulker,
        stashValuables,
        scanMarket,
        repriceAuction,
        claimOrder,
        arbitrage,
        snipeAuction,
        restockOrder,
        dryKelp,
        listAuction,
        sellGoods,
        pullSurplus,
        postOrder,
        shop,
        storeOverflow,
        *farmTasks.toTypedArray(),
        expandFarm,
        depositSurplus,
        shelter,
        patrol,
    )
}
