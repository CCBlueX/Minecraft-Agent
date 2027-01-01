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
package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item

/**
 * What a [SpeedrunPlanner] plans from: what the player carries and what is near it. Structures are null unless they
 * are still worth a visit. [food] counts what it can eat,
 * [obsidianMissing] what a portal frame near still needs.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class SpeedrunState(
    public val dimension: String = Level.OVERWORLD,
    public val items: Map<Item, Int> = emptyMap(),
    public val food: Int = 0,
    public val foodLevel: Int = 20,
    public val isBadlyHurt: Boolean = false,
    public val isNight: Boolean = false,
    public val preyNear: Boolean = false,
    public val tableNear: Boolean = false,
    public val furnaceNear: Boolean = false,
    public val gravelNear: Boolean = false,
    public val village: BlockPos? = null,
    public val lootChest: BlockPos? = null,
    public val knownStructures: List<KnownStructure> = emptyList(),
    public val obsidianMissing: Int = 10,
    public val portalSiteNear: Boolean = false,
    public val netherPortalLit: Boolean = false,
    public val fortressNear: Boolean = true,
    public val bastionNear: Boolean = true,
    public val netherBlindTarget: Pair<Int, Int>? = null,
    public val strongholdEstimate: StrongholdEstimate? = null,
    public val aboveStronghold: Boolean = false,
    public val inStronghold: Boolean = false,
    public val endPortalFound: Boolean = false,
    public val endPortalLit: Boolean = false,
    public val dragonAlive: Boolean = true,
    public val dragonBeaten: Boolean = false,
) {

    public fun count(item: Item): Int = items[item] ?: 0

    public fun count(matching: Collection<Item>): Int = matching.sumOf(::count)
}
