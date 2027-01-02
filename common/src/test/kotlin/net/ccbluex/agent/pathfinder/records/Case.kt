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

package net.ccbluex.agent.pathfinder.records

import com.sun.management.ThreadMXBean
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.StageDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Costs
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.pathfinder.walk.Water
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.management.ManagementFactory

/**
 * Where a recorded search goes, written the way Rust reads it back.
 *
 * @agent claude-opus-5-6
 */
internal sealed interface Goal {

    fun destination(start: Vec3, terrain: Terrain): Destination

    class Blocks(val positions: List<BlockPos>) : Goal {
        constructor(x: Int, y: Int, z: Int) : this(listOf(BlockPos(x, y, z)))

        override fun destination(start: Vec3, terrain: Terrain) = BlockDestination(positions)

        override fun toString() = "block ${positions.line()}"
    }

    class Near(val center: Vec3, val radius: Double) : Goal {
        override fun destination(start: Vec3, terrain: Terrain) = NearDestination(center, radius)

        override fun toString() = "near ${center.line()} $radius"
    }

    class Stage(val center: Vec3, val radius: Double, val range: Double) : Goal {
        override fun destination(start: Vec3, terrain: Terrain) =
            StageDestination(NearDestination(center, radius), start, range, terrain)

        override fun toString() = "stage ${center.line()} $radius $range"
    }
}

/**
 * The abilities of a recorded walker as plain values.
 *
 * @agent claude-opus-5-6
 */
internal data class Walker(
    val canBreak: Boolean = false,
    val canPlace: Boolean = false,
    val placeableBlocks: Int = if (canPlace) 64 else 0,
    val canParkour: Boolean = false,
    val riskyJumps: Boolean = false,
    val canSprint: Boolean = true,
    val safeFall: Int = 3,
    val waterFall: Int = 20,
    val air: Int = Water.MAX_AIR,
    val jumpClimbs: Boolean = true,
    val bridgeTicks: Double = Costs.PLACE,
    val health: Float = 0f,
    val safeBridges: Boolean = false,
    val opensDoors: Boolean = true,
    val breakTicks: Double = 20.0,
    val avoid: List<BlockPos> = emptyList(),
    val unbreakable: List<BlockPos> = emptyList(),
    val reserved: List<BlockPos> = emptyList(),
    val motion: MotionTraits = MotionTraits.DEFAULT,
) {
    val abilities = WalkAbilities(
        canBreak, canPlace, placeableBlocks, canParkour, riskyJumps, canSprint, safeFall, waterFall, { breakTicks },
        avoid.packed(), air, motion, jumpClimbs, bridgeTicks, unbreakable.packed(), health, reserved.packed(),
    ).also { it.safeBridges = safeBridges }

    fun lines(): List<String> = listOf(
        listOf(
            "walk", canBreak.bit, canPlace.bit, placeableBlocks, canParkour.bit, riskyJumps.bit, canSprint.bit,
            safeFall, waterFall, air, jumpClimbs.bit, bridgeTicks, health, safeBridges.bit, opensDoors.bit,
        ).joinToString(" "),
        "traits ${motion.walkingSpeed} ${motion.jumpStrength} ${motion.jumpBoostPower}",
        "breakTicks $breakTicks",
        "avoid ${avoid.line()}",
        "unbreakable ${unbreakable.line()}",
        "reserved ${reserved.line()}",
    )

    private fun List<BlockPos>.packed() = LongOpenHashSet(map { it.asLong() })
}

/**
 * One finished search with what it took.
 *
 * @agent claude-opus-5-6
 */
internal class Finished(
    val terrain: Terrain,
    val search: RouteSearch,
    val outcome: Outcome<Route>,
    val nanos: Long,
    val allocatedBytes: Long,
)

/**
 * One search to record: a [walker] in [scene] from [start] to [goal].
 *
 * @agent claude-opus-5-6
 */
internal class Case(
    val name: String,
    val scene: Scene,
    val start: Vec3,
    val goal: Goal,
    val walker: Walker = Walker(),
    val maxVisitedNodes: Int = 20_000,
) {
    fun run(): Finished {
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        val limits = Limits(64.0, maxVisitedNodes = maxVisitedNodes, maxComputeNanos = Long.MAX_VALUE)
        val allocated = threads.currentThreadAllocatedBytes
        val began = System.nanoTime()
        val terrain = Terrain(scene, canOpenDoors = walker.opensDoors)
        val search = RouteSearch(terrain, start, goal.destination(start, terrain), walker.abilities, limits)
        val outcome = search.advanceToEnd()
        val nanos = System.nanoTime() - began
        return Finished(terrain, search, outcome, nanos, threads.currentThreadAllocatedBytes - allocated)
    }
}

/**
 * @agent claude-opus-5-6
 */
internal val Boolean.bit: Int
    get() = if (this) 1 else 0

/**
 * @agent claude-opus-5-6
 */
internal fun BlockPos.line() = "$x $y $z"

/**
 * @agent claude-opus-5-6
 */
internal fun Vec3.line() = "$x $y $z"

/**
 * @agent claude-opus-5-6
 */
internal fun List<BlockPos>.line() = (listOf(size.toString()) + map { it.line() }).joinToString(" ")
