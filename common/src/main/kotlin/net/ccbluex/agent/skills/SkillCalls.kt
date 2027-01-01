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

@file:JvmName("SkillCalls")

package net.ccbluex.agent.skills

import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.dragon.DragonFightOptions
import net.ccbluex.agent.skills.dragon.DragonResult
import net.ccbluex.agent.skills.dragon.fightEnderDragon
import net.ccbluex.agent.skills.games.speedrun.VillageLootResult
import net.ccbluex.agent.skills.games.speedrun.lootVillage
import net.ccbluex.agent.skills.gather.climbToSurface
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.nether.huntBlazes
import net.ccbluex.agent.skills.nether.searchNetherStructure
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castNetherPortal
import net.ccbluex.agent.skills.portal.enterNetherPortal
import net.ccbluex.agent.skills.stronghold.EndPortalRoom
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.skills.stronghold.locateStronghold
import net.ccbluex.agent.skills.stronghold.prepareAndEnterEndPortal
import net.ccbluex.agent.skills.stronghold.searchStrongholdForPortalRoom
import net.ccbluex.agent.tick.TickScope
import java.util.function.Consumer

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.castNetherPortal(scope: TickScope, radius: Int, ended: Consumer<PortalResult>) {
    scope.launch { ended.accept(castNetherPortal(radius)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.enterNetherPortal(scope: TickScope, ended: Consumer<Boolean>) {
    scope.launch { ended.accept(enterNetherPortal()) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.lootVillage(scope: TickScope, radius: Int, ended: Consumer<VillageLootResult>) {
    scope.launch { ended.accept(lootVillage(radius = radius)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.searchNetherStructure(scope: TickScope, structure: NetherStructure, ended: Consumer<BlockPos?>) {
    scope.launch { ended.accept(searchNetherStructure(structure = structure)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.huntBlazes(scope: TickScope, targetRods: Int, ended: Consumer<Boolean>) {
    scope.launch { ended.accept(huntBlazes(targetRods = targetRods)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.barterWithPiglins(scope: TickScope, goals: BarterGoals, ended: Consumer<Boolean>) {
    scope.launch { ended.accept(barterWithPiglins(goals = goals)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.locateStronghold(scope: TickScope, ended: Consumer<StrongholdEstimate?>) {
    scope.launch { ended.accept(locateStronghold()) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.searchStrongholdForPortalRoom(scope: TickScope, ended: Consumer<EndPortalRoom?>) {
    scope.launch { ended.accept(searchStrongholdForPortalRoom()) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.prepareAndEnterEndPortal(scope: TickScope, ended: Consumer<Boolean>) {
    scope.launch { ended.accept(prepareAndEnterEndPortal()) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.fightEnderDragon(scope: TickScope, options: DragonFightOptions, ended: Consumer<DragonResult>) {
    scope.launch { ended.accept(fightEnderDragon(options = options)) }
}

/** @agent claude-opus-5-6 */
@ExperimentalAgentApi
public fun Agent.climbToSurface(scope: TickScope, ended: Consumer<Boolean>) {
    scope.launch { ended.accept(climbToSurface()) }
}
