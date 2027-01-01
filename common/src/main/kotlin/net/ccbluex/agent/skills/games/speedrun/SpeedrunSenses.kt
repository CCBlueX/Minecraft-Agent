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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gather.Prey
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.gather.depth
import net.ccbluex.agent.skills.gather.digStart
import net.ccbluex.agent.skills.gather.findFarBlock
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.passesCave
import net.ccbluex.agent.skills.nether.NetherRegion
import net.ccbluex.agent.skills.nether.NetherRegions
import net.ccbluex.agent.skills.nether.NetherStructures
import net.ccbluex.agent.skills.portal.PortalFrames
import net.ccbluex.agent.skills.stronghold.StrongholdBlocks
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.skills.stronghold.findEndPortalRoom
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Animal
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import kotlin.math.hypot

/**
 * Reads the [SpeedrunState] off the world and keeps what a run learns on its way.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class SpeedrunSenses(private val agent: Agent, private val options: SpeedrunOptions) {

    var stronghold: StrongholdEstimate? = null
    var dragonBeaten = false
    var lavaSearches = 0
    private val lostTables = HashSet<BlockPos>()
    val regionsWithoutFortress = HashSet<NetherRegion>()
    val regionsWithoutBastion = HashSet<NetherRegion>()

    private val level get() = agent.body.level
    private val player get() = agent.body.player

    /**
     * The state now; only places [isOpen] lets through are still worth a visit.
     */
    fun read(isOpen: (SpeedrunGoal.Place) -> Boolean): SpeedrunState {
        val stacks = carried()
        val items = stacks.groupingBy { it.item }.fold(0) { sum, stack -> sum + stack.count }
        val feet = player.blockPosition()
        val state = SpeedrunState(
            dimension = level.dimension(),
            items = items,
            food = stacks.filter(Eat::isFood).sumOf { it.count },
            foodLevel = player.foodData.foodLevel,
            isBadlyHurt = player.health <= BADLY_HURT,
            isNight = level.isDarkOutside,
            tableNear = findTable(feet) != null,
            furnaceNear = hasNear(feet, Blocks.FURNACE),
            netherPortalLit = PortalFrames.findLitPortal(level, feet, radius = 24) != null,
            strongholdEstimate = stronghold,
            dragonAlive = isDragonAlive(),
            dragonBeaten = dragonBeaten,
        )
        return when (state.dimension) {
            Level.OVERWORLD -> overworld(state, feet, isOpen)
            Level.NETHER -> nether(state, feet, isOpen)
            else -> state
        }
    }

    private fun overworld(
        state: SpeedrunState,
        feet: BlockPos,
        isOpen: (SpeedrunGoal.Place) -> Boolean,
    ): SpeedrunState {
        if (stronghold == null) {
            stronghold = options.structures.locate(StructureKind.STRONGHOLD, feet).firstOrNull()?.let(::estimateAt)
        }
        val estimate = stronghold
        val portalRoom = agent.findEndPortalRoom(radius = 28)
        return state.copy(
            preyNear = agent.depth() <= SHALLOW && level.isBrightOutside &&
                level.getEntitiesOfClass(
                    Animal::class.java, player.boundingBox.inflate(PREY_RANGE, SHALLOW, PREY_RANGE),
                ) { it.isAlive && !it.isBaby && Prey.FOOD.matches(it) }.isNotEmpty(),
            village = OverworldStructures.findVillage(level, feet, radius = 40)?.center
                ?.takeIf { isOpen(SpeedrunGoal.LootVillage(it)) },
            gravelNear = agent.findFarBlock(Resource.GRAVEL, emptySet(), ::staysClear, NEAR_TICKS) != null,
            lootChest = OverworldStructures.findLootChests(level, feet, radius = 24)
                .filter { level.getHeight(it.x, it.z) - it.y <= CHEST_DEPTH }
                .firstOrNull { isOpen(SpeedrunGoal.LootChest(it)) },
            knownStructures = known(feet, isOpen, StructureKind.VILLAGE, StructureKind.RUINED_PORTAL),
            obsidianMissing = PortalFrames.findExisting(level, feet)?.missingFrame(level)?.size
                ?: state.obsidianMissing,
            portalSiteNear = PortalFrames.findSites(level, feet).isNotEmpty(),
            strongholdEstimate = estimate,
            aboveStronghold = estimate != null &&
                hypot(player.x - estimate.staircaseX, player.z - estimate.staircaseZ) <= 12.0,
            inStronghold = StrongholdBlocks.detectStronghold(level, feet, radius = 6, depth = 4) != null,
            endPortalFound = portalRoom != null,
            endPortalLit = portalRoom?.isLit(level) == true,
        )
    }

    private fun nether(
        state: SpeedrunState,
        feet: BlockPos,
        isOpen: (SpeedrunGoal.Place) -> Boolean,
    ): SpeedrunState {
        val fortress = NetherStructures.detectFortress(level, feet, radius = 48)
        val bastion = NetherStructures.detectBastion(level, feet, radius = 48)
        fortress?.let { regionsWithoutBastion += NetherRegions.regionOf(it) }
        bastion?.let { regionsWithoutFortress += NetherRegions.regionOf(it) }
        return state.copy(
            knownStructures = known(feet, isOpen, StructureKind.FORTRESS, StructureKind.BASTION),
            fortressNear = fortress != null,
            bastionNear = bastion != null,
            netherBlindTarget = NetherStructures.blindTravelTarget(stronghold, feet.x, feet.z),
        )
    }

    /**
     * Whether the way dug to [cell] passes no cave.
     */
    fun staysClear(cell: BlockPos): Boolean = !passesCave(level, agent.digStart(cell), cell)

    private fun known(
        feet: BlockPos,
        isOpen: (SpeedrunGoal.Place) -> Boolean,
        vararg kinds: StructureKind,
    ): List<KnownStructure> = kinds.mapNotNull { kind ->
        options.structures.locate(kind, feet)
            .firstOrNull { isOpen(SpeedrunGoal.VisitStructure(kind, it)) }
            ?.let { KnownStructure(kind, it) }
    }

    private fun estimateAt(pos: BlockPos) = StrongholdEstimate(
        x = pos.x.toDouble(),
        z = pos.z.toDouble(),
        chunkX = pos.x shr 4,
        chunkZ = pos.z shr 4,
        errorRadius = 0.0,
        parallaxDegrees = 0.0,
        throwsUsed = 0,
    )

    /**
     * Forgets the crafting table near that it could not use, as one behind other blocks; whether there was one.
     */
    fun forgetTable(): Boolean = findTable(player.blockPosition())?.let(lostTables::add) == true

    private fun findTable(feet: BlockPos): BlockPos? = level.nearestBlocks(feet, 16, 8, 1) { pos, state ->
        state.`is`(Blocks.CRAFTING_TABLE) && pos !in lostTables
    }.firstOrNull()

    private fun hasNear(feet: BlockPos, block: Block): Boolean =
        level.nearestBlocks(feet, 16, 8, 1) { _, state -> state.`is`(block) }.isNotEmpty()

    private fun isDragonAlive(): Boolean {
        if (level.dimension() != Level.END) return !dragonBeaten
        val island = AABB.ofSize(player.position(), 320.0, 320.0, 320.0)
        return level.getEntitiesOfClass(EnderDragon::class.java, island) { !it.isDeadOrDying }.isNotEmpty()
    }

    private fun carried(): List<ItemStack> =
        ((0 until Inventory.INVENTORY_SIZE) + Inventory.SLOT_OFFHAND).map(player.inventory::getItem)
            .filter { !it.isEmpty }

    private companion object {
        const val PREY_RANGE = 24.0
        const val BADLY_HURT = 10f
        const val CHEST_DEPTH = 10
        const val SHALLOW = 8.0
        const val NEAR_TICKS = 800.0
    }
}
