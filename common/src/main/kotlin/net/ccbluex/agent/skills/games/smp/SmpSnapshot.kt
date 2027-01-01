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
import net.ccbluex.agent.skills.market.AuctionBook

/**
 * What a bot still knows after a restart.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class SmpSnapshot @JvmOverloads constructor(
    public val bases: BasesSnapshot = BasesSnapshot(),
    public val auctions: AuctionBook.Snapshot = AuctionBook.Snapshot(),
    public val market: MarketSnapshot = MarketSnapshot(),
    public val farmYields: Map<FarmSource, FarmYield> = emptyMap(),
    public val shulkers: List<ShulkerEntry> = emptyList(),
    public val ticks: Long = 0L,
)
