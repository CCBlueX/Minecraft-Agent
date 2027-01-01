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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.Player
import java.util.UUID
import kotlin.math.abs

/**
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L132-L338)
 */
internal class Trails {

    private class Placement(val tick: Int, val pos: BlockPos)

    private val trails = HashMap<UUID, Trail>()
    private val placements = ArrayDeque<Placement>()

    operator fun get(id: UUID): Trail? = trails[id]

    fun record(players: List<Player>, tick: Int) {
        val present = HashSet<UUID>()
        for (player in players) {
            if (player.isSpectator) {
                continue
            }
            present.add(player.uuid)
            trails.getOrPut(player.uuid) { Trail() }.add(player, Sample.of(player, tick))
        }
        trails.keys.retainAll(present)
        while (placements.isNotEmpty() && tick - placements.first().tick > PLACEMENT_TICKS) {
            placements.removeFirst()
        }
    }

    fun blockPlaced(pos: BlockPos, tick: Int) {
        placements.addLast(Placement(tick, pos.immutable()))
    }

    /**
     * @agent claude-opus-5-6
     */
    fun kinematics(target: Player, shooter: Player, teams: Teams): Kinematics? {
        val trail = trails[target.uuid]?.takeIf { it.size >= 2 } ?: return null
        val sample = trail.last
        val staleTicks = trail.staleTicks
        val present = when {
            staleTicks <= 1 -> 1.0
            staleTicks == 2 -> 0.55
            staleTicks < Trail.REST_TICKS -> 0.18
            else -> 0.0
        }
        return Kinematics(
            sample = sample,
            momentum = trail.momentum.fading(present),
            staleTicks = staleTicks,
            jumps = trail.jumps,
            average = trail.average,
            turn = trail.turn,
            isViewFrozen = trail.isViewFrozen,
            stillTicks = trail.stillTicks,
            isSettled = trail.size >= 6 && trail.recentRise < 0.12,
            isBuilding = hasPlacedNear(sample.pos) || sample.isSneaking && sample.isHoldingBlock,
            opponentDistance = opponentDistance(target, shooter, teams),
        )
    }

    fun clear() {
        trails.clear()
        placements.clear()
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun opponentDistance(target: Player, shooter: Player, teams: Teams): Double {
        val pos = target.serverPosition
        return trails.values.asSequence().map { it.player }
            .filter { it.uuid != target.uuid && it.uuid != shooter.uuid && !teams.areAllies(target, it) }
            .plus(shooter)
            .map { it.serverPosition }
            .filter { abs(it.y - pos.y) <= 4.0 }
            .minOfOrNull { it.distanceTo(pos) } ?: Double.POSITIVE_INFINITY
    }

    private fun hasPlacedNear(pos: Vec3): Boolean = placements.any {
        val dx = it.pos.x + 0.5 - pos.x
        val dy = it.pos.y - pos.y
        val dz = it.pos.z + 0.5 - pos.z
        dx * dx + dz * dz <= 20.25 && dy in -2.5..1.5
    }

    private companion object {
        const val PLACEMENT_TICKS = 16
    }
}
