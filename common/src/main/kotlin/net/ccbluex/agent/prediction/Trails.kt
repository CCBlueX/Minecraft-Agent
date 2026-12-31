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
import kotlin.math.sqrt

/**
 * What the players around did lately and where blocks were placed, fed once a tick.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L132-L338)
 */
internal class Trails {

    private class Placement(val tick: Int, val pos: BlockPos)

    private val trails = HashMap<UUID, Trail>()
    private val placements = ArrayDeque<Placement>()

    operator fun get(id: UUID): Trail? = trails[id]

    /**
     * Adds what [players] do at [tick] and forgets everyone else, spectators too.
     */
    fun record(players: List<Player>, tick: Int) {
        val present = HashSet<UUID>()
        for (player in players) {
            if (player.isSpectator) {
                continue
            }
            present.add(player.uuid)
            trails.getOrPut(player.uuid) { Trail() }.add(Sample.of(player, tick))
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
     * How the player [id] moves at [tick], for the one [shooterId] who aims at it; null until it was seen twice.
     */
    fun kinematics(id: UUID, shooterId: UUID, tick: Int): Kinematics? {
        val trail = trails[id]?.takeIf { it.size >= 2 } ?: return null
        val sample = trail.last
        val changes = trail.changes()
        val velocity = Velocity.of(changes, sample)
        val average = trail.averageVelocity() ?: Vec3(velocity.x, 0.0, velocity.z)
        val hasPlaced = hasPlacedNear(sample.pos, tick)
        return Kinematics(
            sample = sample,
            velocity = velocity,
            turnRate = trail.turnRate,
            recentTurn = trail.recentTurn,
            habits = Habits(
                ticks = trail.size,
                averageVelocity = Vec3(average.x, trail.climbRate(), average.z),
                center = trail.center(24),
                confinement = trail.confinement(),
                airShare = trail.airShare(),
                straightness = trail.straightness(),
                persistence = trail.persistence(),
                jumps = trail.jumps(),
                reversals = Trail.reversals(changes),
                stillTicks = trail.stillTicks(),
                recentRise = trail.recentRise(),
            ),
            isBuilding = hasPlaced || sample.isSneaking && sample.isHoldingBlock,
            nearestOther = nearestOther(id, shooterId, sample),
        )
    }

    fun clear() {
        trails.clear()
        placements.clear()
    }

    private fun nearestOther(id: UUID, shooterId: UUID, sample: Sample): OtherPlayer? {
        var nearest: Trail? = null
        var nearestSqr = Double.POSITIVE_INFINITY
        for ((otherId, other) in trails) {
            if (otherId == id || otherId == shooterId) {
                continue
            }
            val isTeammate = sample.armorColor != null && other.last.armorColor == sample.armorColor
            if (isTeammate || abs(other.last.pos.y - sample.pos.y) > 4.0) {
                continue
            }
            val distanceSqr = other.last.pos.distanceToSqr(sample.pos)
            if (distanceSqr < nearestSqr) {
                nearestSqr = distanceSqr
                nearest = other
            }
        }
        return nearest?.let { OtherPlayer(it.last.pos, sqrt(nearestSqr), it.recentVelocity()) }
    }

    private fun hasPlacedNear(pos: Vec3, tick: Int): Boolean = placements.any {
        val dx = it.pos.x + 0.5 - pos.x
        val dy = it.pos.y - pos.y
        val dz = it.pos.z + 0.5 - pos.z
        tick - it.tick <= 16 && dx * dx + dz * dz <= 20.25 && dy in -2.5..1.5
    }

    private companion object {
        const val PLACEMENT_TICKS = 40
    }
}
