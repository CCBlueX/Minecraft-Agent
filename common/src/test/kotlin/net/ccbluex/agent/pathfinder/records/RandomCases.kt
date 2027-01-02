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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.Columns
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import java.util.Random

private const val HEIGHT = 40

/**
 * Searches in random places about [width] blocks wide, the same ones for the same [seed].
 *
 * @agent claude-opus-5-6
 */
internal class RandomCases(private val seed: Long, private val width: Int) {

    private enum class Place(val walkers: List<Walker>, val build: Places.(Random) -> TestWorld) {
        WALLS(EVERY, { walls() }),
        HILLS(EVERY, { hills(3 + it.nextInt(8)) }),
        ROOMS(listOf(WALK, WALK.copy(opensDoors = false), BREAK), { rooms() }),
        POOLS(listOf(WALK, WALK, PLACE, WALK.copy(air = 60)), { pools() }),
        CAVES(listOf(WALK, BREAK, PLACE, BOTH, JUMP), { caves(10) }),
        HAZARDS(listOf(WALK, JUMP, PLACE, BREAK), { hazards() }),
        LEDGES(listOf(WALK, HEALTHY, PLACE, BOTH, SAFE), { ledges() }),
        COURSE(listOf(RISKY, RISKY, RISKY_PLACE, BOOSTED), { course(hasFloor = false) }),
        LOW_COURSE(listOf(JUMP, JUMP, RISKY), { course(hasFloor = true) }),
        ISLANDS(listOf(RISKY, RISKY, PLACE), { islands() }),
        LABYRINTH(listOf(WALK, WALK, BREAK), { labyrinth() }),
    }

    fun take(count: Int): List<Case> = List(count) { index ->
        val place = Place.entries[index % Place.entries.size]
        case(place, place.walkers[index / Place.entries.size % place.walkers.size], index)
    }

    private fun case(place: Place, walker: Walker, index: Int): Case {
        val random = Random(seed * 1_000_003 + index)
        val across = width - 4 + random.nextInt(9)
        val world = place.build(Places(random, across), random)
        val known = if (random.nextInt(8) == 0) Columns(0, 0, across - 3, across) else Columns()
        val scene = Scene(world, BlockPos(0, -8, 0), BlockPos(across + 4, HEIGHT, across + 4), known)
        val footholds = scene.footholds()
        val isCourse = place == Place.COURSE || place == Place.LOW_COURSE
        val onTop = if (place == Place.LOW_COURSE) footholds.filter { it.y > scene.min.y + 1 } else footholds
        val from = if (isCourse) onTop.minBy { it.x } else footholds[random.nextInt(footholds.size)]
        val to = List(4) { onTop[random.nextInt(onTop.size)] }.maxBy { it.distSqr(from) }
        val walks = walker.copy(
            breakTicks = listOf(5.0, 20.0, 60.0)[random.nextInt(3)],
            avoid = if (random.nextInt(8) == 0) List(3) { footholds[random.nextInt(footholds.size)] } else emptyList(),
        )
        return Case(
            name = "${place.name.lowercase()}_$index",
            scene = scene,
            start = Vec3.atBottomCenterOf(from),
            goal = goal(random, to, across),
            walker = walks,
            maxVisitedNodes = if (walker.canParkour) 20_000 else 8_000,
        )
    }

    private fun goal(random: Random, to: BlockPos, across: Int): Goal {
        val center = Vec3.atBottomCenterOf(to)
        return when (random.nextInt(12)) {
            0, 1 -> Goal.Near(center, 1.0 + random.nextInt(3))
            2, 3 -> Goal.Stage(center, 1.0, across / 2.0)
            4 -> Goal.Blocks(listOf(to.above(6)))
            5 -> Goal.Blocks(listOf(to, to.offset(1, 0, 0), to.offset(0, 0, 1)))
            else -> Goal.Blocks(listOf(to))
        }
    }

    private companion object {
        val WALK = Walker()
        val BREAK = Walker(canBreak = true)
        val PLACE = Walker(canPlace = true)
        val BOTH = Walker(canBreak = true, canPlace = true)
        val JUMP = Walker(canParkour = true)
        val RISKY = Walker(canParkour = true, riskyJumps = true)
        val RISKY_PLACE = Walker(canPlace = true, canParkour = true, riskyJumps = true)
        val BOOSTED = RISKY.copy(motion = MotionTraits(0.1f, 0.42f, 0.1f))
        val HEALTHY = Walker(health = 20f)
        val SAFE = Walker(canPlace = true, health = 20f, safeBridges = true)
        val EVERY = listOf(WALK, BREAK, PLACE, BOTH, JUMP)
    }
}

/**
 * Searches across places a hundred blocks wide, a few of each kind.
 *
 * @agent claude-opus-5-6
 */
internal fun largeCases(): List<Case> {
    val width = 100
    val parkour = Walker(canParkour = true)
    val random = Random(41)
    val places = Places(random, width)
    val walls = places.walls()
    return listOf(
        Triple("walls", walls, Walker()),
        Triple("walls_parkour", walls, parkour),
        Triple("walls_break_place", walls, Walker(canBreak = true, canPlace = true)),
        Triple("hills", places.hills(25), Walker()),
        Triple("islands_risky", places.islands(), Walker(canParkour = true, riskyJumps = true)),
        Triple("cave", places.caves(HEIGHT), Walker()),
        Triple("labyrinth", places.labyrinth(), Walker()),
    ).flatMap { (name, world, walker) ->
        val scene = Scene(world, BlockPos(0, 0, 0), BlockPos(width, HEIGHT + 1, width))
        val footholds = scene.footholds()
        List(5) { index ->
            val from = footholds[random.nextInt(footholds.size)]
            val to = List(5) { footholds[random.nextInt(footholds.size)] }.maxBy { it.distSqr(from) }
            Case("${name}_$index", scene, Vec3.atBottomCenterOf(from), Goal.Blocks(listOf(to)), walker, 40_000)
        }
    }
}
