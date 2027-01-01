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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.craft.countOf
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.smeltSideBySide
import net.ccbluex.agent.skills.dragon.DragonResult
import net.ccbluex.agent.skills.dragon.fightEnderDragon
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.gather.climbToSurface
import net.ccbluex.agent.skills.gather.depth
import net.ccbluex.agent.skills.gather.digShaft
import net.ccbluex.agent.skills.gather.digStart
import net.ccbluex.agent.skills.gather.findFarBlock
import net.ccbluex.agent.skills.gather.explore
import net.ccbluex.agent.skills.gather.fillWater
import net.ccbluex.agent.skills.gather.findLava
import net.ccbluex.agent.skills.gather.gather
import net.ccbluex.agent.skills.gather.passesCave
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.gather.huntFor
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.BastionRouting
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.nether.huntBlazes
import net.ccbluex.agent.skills.nether.netherBlindTravel
import net.ccbluex.agent.skills.nether.raidBastionForGold
import net.ccbluex.agent.skills.nether.searchNetherStructure
import net.ccbluex.agent.skills.portal.PortalFrames
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castNetherPortal
import net.ccbluex.agent.skills.portal.enterNetherPortal
import net.ccbluex.agent.skills.stronghold.digDownToStronghold
import net.ccbluex.agent.skills.stronghold.enterEndPortal
import net.ccbluex.agent.skills.stronghold.locateStronghold
import net.ccbluex.agent.skills.stronghold.prepareAndEnterEndPortal
import net.ccbluex.agent.skills.stronghold.searchStrongholdForPortalRoom
import net.ccbluex.agent.world.item.Items

/**
 * Plays every [SpeedrunGoal] with the skill made for it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class SpeedrunSkills(
    private val agent: Agent,
    private val options: SpeedrunOptions,
    private val senses: SpeedrunSenses,
) {

    suspend fun play(goal: SpeedrunGoal): GoalResult = when (goal) {
        is SpeedrunGoal.Obtain -> obtain(goal.step)
        is SpeedrunGoal.LootVillage -> agent.lootVillage().tookAnything.orFailed("nothing to take")
        is SpeedrunGoal.LootChest -> (agent.lootSpeedrunChest(goal.at) > 0).orFailed("nothing to take")
        is SpeedrunGoal.ExcavateBuriedTreasure -> excavate(goal.at)
        is SpeedrunGoal.VisitStructure -> travelTo(goal.at.x, goal.at.z, 12.0)
        SpeedrunGoal.Explore -> agent.explore().orFailed("no way on")
        SpeedrunGoal.FindLava -> findLava().orFailed("no way on")
        SpeedrunGoal.FillWater -> agent.fillWater().orFailed("no water reached")
        SpeedrunGoal.CastNetherPortal -> agent.castNetherPortal().toGoalResult()
        SpeedrunGoal.EnterNetherPortal, SpeedrunGoal.ReturnToOverworld ->
            agent.enterNetherPortal().orFailed("no portal entered")
        is SpeedrunGoal.SearchNether -> search(goal.structure)
        is SpeedrunGoal.HuntBlazes -> agent.huntBlazes(targetRods = goal.rods).orFailed("too few rods")
        is SpeedrunGoal.BarterPiglins -> barter(goal.pearls)
        is SpeedrunGoal.BlindTravel -> blindTravel(goal)
        SpeedrunGoal.LocateStronghold -> locateStronghold()
        is SpeedrunGoal.TravelToStronghold -> travelTo(goal.estimate.staircaseX, goal.estimate.staircaseZ, 6.0)
        is SpeedrunGoal.DescendToStronghold ->
            (agent.digDownToStronghold() != null).orFailed("the shaft was not safe to dig")
        SpeedrunGoal.SearchPortalRoom ->
            (agent.searchStrongholdForPortalRoom() != null).orFailed("no portal room found")
        SpeedrunGoal.EnterEndPortal -> agent.prepareAndEnterEndPortal().orFailed("End portal not entered")
        SpeedrunGoal.FightDragon -> fightDragon()
        SpeedrunGoal.EnterReturnPortal -> leaveEnd()
        SpeedrunGoal.Done -> GoalResult.Reached
    }

    private suspend fun findLava(): Boolean =
        agent.findLava(digs = ++senses.lavaSearches > SURFACE_SEARCHES || agent.depth() > TREE_DEPTH) {
            PortalFrames.findSites(agent.body.level, it).isNotEmpty()
        }

    private suspend fun obtain(step: Step): GoalResult = when (step) {
        is Step.Gather ->
            (step.resource == Resource.STONE && digForStone(step.count) || gather(step)).orFailed("none in reach")
        is Step.Hunt -> agent.huntFor(step.prey).orFailed("none in reach")
        is Step.Craft -> (agent.craft(step.recipe, step.times) > 0 || step.recipe.needsTable && senses.forgetTable())
            .orFailed("could not craft")
        is Step.Smelt ->
            (agent.smeltSideBySide(step.input, step.count, step.fuels) > 0).orFailed("could not smelt")
        is Step.Stuck -> GoalResult.Failed(step.reason)
    }

    private suspend fun gather(step: Step.Gather): Boolean {
        if (step.resource == Resource.LOGS && agent.depth() > TREE_DEPTH) agent.climbToSurface()
        return agent.gather(step.resource, step.count) { cell ->
            step.resource == Resource.LOGS || staysClear(cell)
        }
    }

    /**
     * Walks to where iron shows in a cave below; over the surface more of them come into view than along a tunnel.
     */
    private suspend fun goOverIron() {
        repeat(IRON_SEARCHES) {
            val iron = agent.findFarBlock(Resource.IRON, emptySet(), ::staysClear)
            if (iron != null) {
                agent.goTo(Vec3.atBottomCenterOf(agent.digStart(iron)), 1.0)
                return
            }
            if (!agent.explore()) return
        }
    }

    private fun staysClear(cell: BlockPos) = !passesCave(agent.body.level, agent.digStart(cell), cell)

    /**
     * Digs straight down for stone where iron shows below, as both are on the way then, and lava as well.
     */
    private suspend fun digForStone(count: Int): Boolean {
        if (agent.depth() > STONE_DEPTH) return false
        if (agent.pickaxeTier() < Resource.IRON.tier) goOverIron()
        fun carried() = agent.countOf(Resource.STONE.drops)
        val before = carried()
        agent.digShaft(count * 2) { carried() < before + count }
        return carried() > before
    }

    private suspend fun excavate(at: BlockPos): GoalResult {
        val walk = travelTo(at.x, at.z, 24.0)
        if (walk is GoalResult.Failed) return walk
        return (agent.excavateBuriedTreasure(at.x shr 4, at.z shr 4) > 0).orFailed("no chest there")
    }

    private suspend fun travelTo(x: Int, z: Int, radius: Double): GoalResult {
        val goal = Vec3(x + 0.5, agent.body.player.y, z + 0.5)
        return (agent.goTo(goal, radius) == Ending.ARRIVED).orFailed("no way there")
    }

    private suspend fun search(structure: NetherStructure): GoalResult {
        val excluded = when (structure) {
            NetherStructure.FORTRESS -> senses.regionsWithoutFortress
            NetherStructure.BASTION -> senses.regionsWithoutBastion
        }
        return (agent.searchNetherStructure(structure, excludedRegions = excluded) != null).orFailed("none found")
    }

    private suspend fun barter(pearls: Int): GoalResult {
        val body = agent.body
        if (body.player.inventory.countItem(Items.GOLD_INGOT) < pearls &&
            BastionRouting.scan(body.level, body.player.blockPosition(), radius = 24) != null
        ) {
            agent.raidBastionForGold()
        }
        return agent.barterWithPiglins(BarterGoals(enderPearls = pearls)).orFailed("too few pearls")
    }

    private suspend fun blindTravel(goal: SpeedrunGoal.BlindTravel): GoalResult {
        val exit = agent.netherBlindTravel(goal.netherX, goal.netherZ)
        return if (exit is PortalResult.Lit) {
            agent.enterNetherPortal().orFailed("no portal entered")
        } else {
            exit.toGoalResult()
        }
    }

    private suspend fun locateStronghold(): GoalResult {
        val estimate = agent.locateStronghold() ?: return GoalResult.Failed("the eyes gave no bearing")
        senses.stronghold = estimate
        return GoalResult.Reached
    }

    private suspend fun fightDragon(): GoalResult = when (val result = agent.fightEnderDragon(options.dragonOptions)) {
        is DragonResult.Defeated -> {
            senses.dragonBeaten = result.enteredReturnPortal
            GoalResult.Reached
        }
        is DragonResult.Failed -> GoalResult.Failed(result.reason)
    }

    private suspend fun leaveEnd(): GoalResult {
        senses.dragonBeaten = agent.enterEndPortal(radius = 16)
        return senses.dragonBeaten.orFailed("return portal not entered")
    }

    private fun Boolean.orFailed(reason: String): GoalResult =
        if (this) GoalResult.Reached else GoalResult.Failed(reason)

    private fun PortalResult.toGoalResult(): GoalResult = when (this) {
        is PortalResult.Lit -> GoalResult.Reached
        is PortalResult.Built -> GoalResult.Failed("the frame did not light")
        is PortalResult.Failed -> GoalResult.Failed(reason)
    }

    private companion object {

        /**
         * How often it looks for a lava pool on new ground before it digs: a shaft down to the lava costs as much.
         */
        const val SURFACE_SEARCHES = 6
        const val IRON_SEARCHES = 4
        const val STONE_DEPTH = 32
        const val TREE_DEPTH = 8
    }
}
