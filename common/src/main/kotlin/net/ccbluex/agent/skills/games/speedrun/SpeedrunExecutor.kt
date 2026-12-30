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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.smelt
import net.ccbluex.agent.skills.dragon.DragonResult
import net.ccbluex.agent.skills.dragon.fightEnderDragon
import net.ccbluex.agent.skills.gather.explore
import net.ccbluex.agent.skills.gather.fillWater
import net.ccbluex.agent.skills.gather.gather
import net.ccbluex.agent.skills.gather.huntFor
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.BastionRouting
import net.ccbluex.agent.skills.nether.NetherRegion
import net.ccbluex.agent.skills.nether.NetherRegions
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.skills.nether.NetherStructures
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.nether.huntBlazes
import net.ccbluex.agent.skills.nether.netherBlindTravel
import net.ccbluex.agent.skills.nether.raidBastionForGold
import net.ccbluex.agent.skills.nether.searchNetherStructure
import net.ccbluex.agent.skills.portal.PortalFrames
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castAndLightNetherPortal
import net.ccbluex.agent.skills.portal.enterNetherPortal
import net.ccbluex.agent.skills.portal.findInlineLavaPoolSite
import net.ccbluex.agent.skills.portal.findMagmaRavineSite
import net.ccbluex.agent.skills.speedrun.BuriedTreasure
import net.ccbluex.agent.skills.speedrun.OverworldStructures
import net.ccbluex.agent.skills.speedrun.SpeedrunGoal
import net.ccbluex.agent.skills.speedrun.SpeedrunState
import net.ccbluex.agent.skills.speedrun.excavateNearestBuriedTreasure
import net.ccbluex.agent.skills.speedrun.lootSpeedrunChest
import net.ccbluex.agent.skills.speedrun.lootVillage
import net.ccbluex.agent.skills.stronghold.StrongholdBlocks
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.skills.stronghold.digDownTwoByOne
import net.ccbluex.agent.skills.stronghold.enterEndPortal
import net.ccbluex.agent.skills.stronghold.findEndPortalRoom
import net.ccbluex.agent.skills.stronghold.locateStronghold
import net.ccbluex.agent.skills.stronghold.prepareAndEnterEndPortal
import net.ccbluex.agent.skills.stronghold.searchStrongholdForPortalRoom
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.hypot

/**
 * Snapshots live inventory, dimension, and nearby structures into a [SpeedrunState].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal fun senseSpeedrunState(
    agent: Agent,
    options: SpeedrunOptions,
    estimate: StrongholdEstimate?,
    dragonBeaten: Boolean,
    excludedFortressRegions: MutableSet<NetherRegion> = HashSet(),
    excludedBastionRegions: MutableSet<NetherRegion> = HashSet(),
): SpeedrunState {
    val level = agent.body.level
    val player = agent.body.player
    val feet = player.blockPosition()
    val dim = level.dimension()
    val overworld = dim == Level.OVERWORLD
    val nether = dim == Level.NETHER
    val shortcuts = senseOverworldShortcuts(level, feet, overworld, options)
    val netherSense = senseNetherState(level, feet, nether, excludedFortressRegions, excludedBastionRegions)
    val endPortalRoom = if (overworld) agent.findEndPortalRoom(radius = 28) else null
    val blindTarget = if (nether && options.useNetherBlindTravel) {
        NetherStructures.blindTravelTarget(estimate, feet.x, feet.z)
    } else {
        null
    }
    return SpeedrunState(
        dimension = dim,
        items = snapshotItems(player.inventory),
        tableNear = hasBlockNear(level, feet, Blocks.CRAFTING_TABLE),
        furnaceNear = hasBlockNear(level, feet, Blocks.FURNACE),
        villageNear = shortcuts.villageNear,
        buriedTreasureNear = shortcuts.buriedTreasureNear,
        lootChestNear = shortcuts.lootChestNear,
        ruinedPortalNear = shortcuts.ruinedPortalNear,
        lavaPoolNear = shortcuts.surfaceLavaNear,
        magmaRavineNear = shortcuts.magmaRavineNear,
        netherPortalLit = PortalFrames.findLitPortal(level, feet, radius = 24) != null,
        fortressNear = netherSense.fortressNear,
        bastionNear = netherSense.bastionNear,
        netherBlindTarget = blindTarget,
        strongholdEstimate = estimate,
        aboveStronghold = isAboveEstimate(overworld, player.x, player.z, estimate),
        inStronghold = overworld && StrongholdBlocks.detectStronghold(level, feet, radius = 6, depth = 4) != null,
        endPortalFound = endPortalRoom != null,
        endPortalLit = endPortalRoom?.isLit(level) == true,
        dragonAlive = isDragonAliveInEnd(agent, dim, dragonBeaten),
        dragonBeaten = dragonBeaten,
    )
}

private data class OverworldShortcutSense(
    val villageNear: Boolean,
    val buriedTreasureNear: Boolean,
    val lootChestNear: Boolean,
    val ruinedPortalNear: Boolean,
    val surfaceLavaNear: Boolean,
    val magmaRavineNear: Boolean,
)

private data class NetherStructureSense(
    val fortressNear: Boolean,
    val bastionNear: Boolean,
)

@OptIn(ExperimentalAgentApi::class)
private fun senseOverworldShortcuts(
    level: Level,
    feet: BlockPos,
    overworld: Boolean,
    options: SpeedrunOptions,
): OverworldShortcutSense {
    if (!overworld) return OverworldShortcutSense(false, false, false, false, false, false)
    val village = if (options.enableVillageShortcut) OverworldStructures.findVillage(level, feet, radius = 40) else null
    val treasure = if (options.enableBuriedTreasureShortcut) {
        BuriedTreasure.findNearbySites(level, feet, chunkRadius = 1).firstOrNull { it.isBeachOverburden }
    } else {
        null
    }
    val villageDist = village?.let { site ->
        (site.hayBlocks + site.beds + site.chests).minOfOrNull { it.distSqr(feet) }
            ?: site.ironGolems.minOfOrNull { it.blockPosition().distSqr(feet) }
    }
    val treasureCloser = treasure != null &&
        (villageDist == null || treasure.surfacePos.distSqr(feet) < villageDist)
    val surfaceLava = hasSurfaceLavaPoolNear(level, feet)
    val magmaRavine = !surfaceLava && PortalFrames.findMagmaRavineSite(level, feet, radius = 24) != null
    return OverworldShortcutSense(
        villageNear = village != null && !treasureCloser,
        buriedTreasureNear = treasureCloser,
        lootChestNear = OverworldStructures.findLootChests(level, feet, radius = 24).isNotEmpty(),
        ruinedPortalNear = PortalFrames.findExisting(level, feet, radius = 24) != null,
        surfaceLavaNear = surfaceLava,
        magmaRavineNear = magmaRavine,
    )
}

@OptIn(ExperimentalAgentApi::class)
private fun senseNetherState(
    level: Level,
    feet: BlockPos,
    nether: Boolean,
    excludedFortressRegions: MutableSet<NetherRegion>,
    excludedBastionRegions: MutableSet<NetherRegion>,
): NetherStructureSense {
    if (!nether) return NetherStructureSense(fortressNear = true, bastionNear = true)
    val fortressHit = NetherStructures.detectFortress(level, feet, radius = 48)
    val bastionHit = NetherStructures.detectBastion(level, feet, radius = 48)
    fortressHit?.let { excludedBastionRegions += NetherRegions.regionOf(it) }
    bastionHit?.let { excludedFortressRegions += NetherRegions.regionOf(it) }
    return NetherStructureSense(fortressNear = fortressHit != null, bastionNear = bastionHit != null)
}

private fun hasBlockNear(level: Level, feet: BlockPos, block: Block): Boolean =
    level.nearestBlocks(feet, 16, 8, 1) { _, s -> s.`is`(block) }.isNotEmpty()

@OptIn(ExperimentalAgentApi::class)
private fun hasSurfaceLavaPoolNear(level: Level, feet: BlockPos): Boolean =
    PortalFrames.findInlineLavaPoolSite(level, feet, radius = 24) != null ||
        PortalFrames.findLavaPoolSite(level, feet, radius = 24) != null

@OptIn(ExperimentalAgentApi::class)
private fun isAboveEstimate(overworld: Boolean, x: Double, z: Double, estimate: StrongholdEstimate?): Boolean =
    overworld && estimate != null && hypot(x - estimate.staircaseX, z - estimate.staircaseZ) <= 12.0

private fun isDragonAliveInEnd(agent: Agent, dim: String, dragonBeaten: Boolean): Boolean {
    if (dim != Level.END) return !dragonBeaten
    val p = agent.body.player
    val box = AABB(p.x - 160.0, -64.0, p.z - 160.0, p.x + 160.0, 256.0, p.z + 160.0)
    return agent.body.level.getEntitiesOfClass(EnderDragon::class.java, box) { it.isAlive && !it.isDeadOrDying }
        .isNotEmpty()
}

/**
 * Dispatches one planned [SpeedrunGoal] onto the corresponding speedrun skill.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun executeSpeedrunGoal(
    agent: Agent,
    goal: SpeedrunGoal,
    options: SpeedrunOptions,
    estimate: StrongholdEstimate?,
    excludedFortressRegions: Set<NetherRegion> = emptySet(),
    excludedBastionRegions: Set<NetherRegion> = emptySet(),
): GoalOutcome = when (goal) {
    is SpeedrunGoal.Obtain -> GoalOutcome().also { executeObtain(agent, goal.step) }
    SpeedrunGoal.LootVillage -> GoalOutcome().also { agent.lootVillage() }
    SpeedrunGoal.ExcavateBuriedTreasure -> GoalOutcome().also { agent.excavateNearestBuriedTreasure() }
    SpeedrunGoal.LootChest -> GoalOutcome().also { lootNearestChest(agent) }
    SpeedrunGoal.FillWater -> GoalOutcome().also { agent.fillWater() }
    SpeedrunGoal.FindLavaPool -> GoalOutcome().also { agent.explore() }
    SpeedrunGoal.CastAndLightNetherPortal -> GoalOutcome().also { agent.castAndLightNetherPortal() }
    SpeedrunGoal.EnterNetherPortal, SpeedrunGoal.ReturnToOverworld -> GoalOutcome().also { agent.enterNetherPortal() }
    SpeedrunGoal.SearchNetherFortress -> GoalOutcome().also {
        agent.searchNetherStructure(NetherStructure.FORTRESS, excludedRegions = excludedFortressRegions)
    }
    SpeedrunGoal.SearchBastion -> GoalOutcome().also {
        agent.searchNetherStructure(NetherStructure.BASTION, excludedRegions = excludedBastionRegions)
    }
    is SpeedrunGoal.HuntBlazes -> GoalOutcome().also { agent.huntBlazes(targetRods = goal.targetRods) }
    is SpeedrunGoal.BarterPiglins -> GoalOutcome().also {
        val inv = agent.body.player.inventory
        if (inv.countItem(Items.GOLD_INGOT) < 12 &&
            BastionRouting.scan(agent.body.level, agent.body.player.blockPosition(), radius = 24) != null
        ) {
            agent.raidBastionForGold(targetGoldIngots = 24)
        }
        agent.barterWithPiglins(BarterGoals(enderPearls = goal.targetPearls))
    }
    is SpeedrunGoal.BlindTravelToStronghold -> executeBlindTravel(agent, goal)
    SpeedrunGoal.LocateStronghold -> GoalOutcome(estimate = agent.locateStronghold() ?: estimate)
    is SpeedrunGoal.TravelToStronghold -> GoalOutcome().also {
        agent.goTo(Vec3(goal.estimate.staircaseX + 0.5, agent.body.player.y, goal.estimate.staircaseZ + 0.5), 6.0)
    }
    is SpeedrunGoal.DescendToStronghold -> GoalOutcome().also {
        agent.digDownTwoByOne(targetY = -32, stopOnStronghold = true)
    }
    SpeedrunGoal.SearchStrongholdPortalRoom -> GoalOutcome().also { agent.searchStrongholdForPortalRoom() }
    SpeedrunGoal.FillAndEnterEndPortal -> GoalOutcome().also { agent.prepareAndEnterEndPortal() }
    is SpeedrunGoal.FightDragon -> {
        val dragonOpts = options.dragonOptions.copy(
            preferZeroCycle = options.enableZeroCycle || options.dragonOptions.preferZeroCycle,
        )
        val res = agent.fightEnderDragon(dragonOpts)
        GoalOutcome(dragonBeaten = res is DragonResult.Defeated && res.enteredReturnPortal)
    }
    SpeedrunGoal.EnterReturnPortal -> GoalOutcome(dragonBeaten = agent.enterEndPortal(radius = 16))
    SpeedrunGoal.Done -> GoalOutcome(dragonBeaten = true)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun lootNearestChest(agent: Agent) {
    OverworldStructures.findLootChests(agent.body.level, agent.body.player.blockPosition(), radius = 24)
        .firstOrNull()?.let { agent.lootSpeedrunChest(it) }
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun executeBlindTravel(agent: Agent, goal: SpeedrunGoal.BlindTravelToStronghold): GoalOutcome {
    val result = agent.netherBlindTravel(goal.netherX, goal.netherZ, buildExitPortal = true)
    if (result is PortalResult.Lit) agent.enterNetherPortal()
    return GoalOutcome()
}

/**
 * Human-readable status text for [goal].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal fun describeGoal(goal: SpeedrunGoal): String = when (goal) {
    is SpeedrunGoal.Obtain -> "Obtain ${goal.step}"
    SpeedrunGoal.LootVillage -> "Loot village"
    SpeedrunGoal.ExcavateBuriedTreasure -> "Excavate buried treasure"
    SpeedrunGoal.LootChest -> "Loot chest"
    SpeedrunGoal.FillWater -> "Fill water bucket"
    SpeedrunGoal.FindLavaPool -> "Search lava pool"
    SpeedrunGoal.CastAndLightNetherPortal -> "Cast Nether portal"
    SpeedrunGoal.EnterNetherPortal -> "Enter Nether"
    SpeedrunGoal.SearchNetherFortress -> "Search Nether Fortress"
    SpeedrunGoal.SearchBastion -> "Search Bastion"
    is SpeedrunGoal.HuntBlazes -> "Hunt blazes (${goal.targetRods} rods)"
    is SpeedrunGoal.BarterPiglins -> "Barter piglins (${goal.targetPearls} pearls)"
    is SpeedrunGoal.BlindTravelToStronghold -> "Blind travel (${goal.netherX}, ${goal.netherZ})"
    SpeedrunGoal.ReturnToOverworld -> "Return to Overworld"
    SpeedrunGoal.LocateStronghold -> "Triangulate stronghold"
    is SpeedrunGoal.TravelToStronghold -> "Travel to (${goal.estimate.staircaseX}, ${goal.estimate.staircaseZ})"
    is SpeedrunGoal.DescendToStronghold -> "Dig 2x1 into stronghold"
    SpeedrunGoal.SearchStrongholdPortalRoom -> "Search stronghold portal room"
    SpeedrunGoal.FillAndEnterEndPortal -> "Fill & enter End portal"
    is SpeedrunGoal.FightDragon -> if (goal.useOneCycleBeds) "One-cycle Ender Dragon" else "Fight Ender Dragon"
    SpeedrunGoal.EnterReturnPortal -> "Enter exit End portal"
    SpeedrunGoal.Done -> "Complete"
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun executeObtain(agent: Agent, step: Step) {
    when (step) {
        is Step.Gather -> agent.gather(step.resource, step.count)
        is Step.Hunt -> agent.huntFor(step.prey)
        is Step.Craft -> agent.craft(step.recipe, step.times)
        is Step.Smelt -> agent.smelt(step.input, step.count, step.fuels)
        is Step.Stuck -> agent.explore()
    }
}

private fun snapshotItems(inventory: Inventory): Map<Item, Int> {
    val counts = HashMap<Item, Int>()
    for (slot in 0 until Inventory.INVENTORY_SIZE) {
        val stack = inventory.getItem(slot)
        if (!stack.isEmpty) counts[stack.item] = (counts[stack.item] ?: 0) + stack.count
    }
    val offhand = inventory.getItem(Inventory.SLOT_OFFHAND)
    if (!offhand.isEmpty) counts[offhand.item] = (counts[offhand.item] ?: 0) + offhand.count
    return counts
}
