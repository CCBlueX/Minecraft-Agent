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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.LivingEntity

/** @agent claude-opus-5-6 */
public class Blast internal constructor(
    public val position: Vec3,
    public val target: LivingEntity,
    public val targetDistance: Double,
    public val selfDistance: Double,
    public val isCovered: Boolean,
    public val isExposed: Boolean,
)

/** @agent claude-opus-5-6 */
internal object Blasts {

    const val SAFE_DISTANCE = 2.5
    private const val PLACE_REACH = 4.5

    val DEFAULT: List<Score<Blast>> = listOf(
        Score("close", 1.0) { -it.targetDistance },
        Score("safe", 0.55) { it.selfDistance },
        Score("covered", 0.9) { if (it.isCovered) 1.0 else 0.0 },
        Score("exposed", 1.2) { if (it.isExposed) 1.0 else 0.0 },
    )

    fun around(feet: BlockPos): List<BlockPos> =
        (-1..1).flatMap { x -> (-1..1).map { z -> feet.offset(x, 0, z) } }.filter { it != feet }

    fun best(fight: BuiltInFight, cells: List<BlockPos>, blast: (BlockPos) -> Blast): BlockPos? = cells
        .map { it to blast(it) }
        .filter { (_, blast) -> isSafe(fight, blast) }
        .maxByOrNull { (_, blast) -> fight.tactics.blasts.of(blast) + fight.placementNoise() }?.first

    private fun isSafe(fight: BuiltInFight, blast: Blast): Boolean = blast.selfDistance >= SAFE_DISTANCE &&
        blast.position.distanceTo(fight.player.eyePosition) <= PLACE_REACH &&
        (blast.isCovered || blast.targetDistance <= blast.selfDistance - 0.35) &&
        !throwsOff(fight, blast.position)

    fun throwsOff(fight: BuiltInFight, from: Vec3): Boolean = fight.rules.guardsEdges &&
        EdgeGuard.canKnockOffTarget(fight.body.level, from, fight.player.position())
}

/** @agent claude-opus-5-6 */
internal fun BuiltInFight.blast(position: Vec3, target: LivingEntity, isCovered: Boolean): Blast = Blast(
    position, target, position.distanceTo(target.position()), position.distanceTo(player.position()), isCovered,
    target.y >= position.y - 0.25 || !target.onGround(),
)
