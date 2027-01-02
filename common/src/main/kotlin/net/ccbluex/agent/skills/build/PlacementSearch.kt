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

package net.ccbluex.agent.skills.build

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.isSeen
import net.ccbluex.agent.skills.Agent

/**
 * The clicks on a face of a solid neighbour of [pos], or with [onItself] of the block at [pos], that [gives] what is
 * wanted there with the rotation from the eyes to the click, from spots on each side at one to three blocks, or one
 * beside those, or from here; from spots nothing of the build covers first, then nearest, those that need [scaffold]
 * last.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.clicks(
    pos: BlockPos,
    scaffold: Scaffold,
    onItself: Boolean = false,
    gives: (Click, ViewRotation) -> Boolean,
): List<Click> {
    val level = body.level
    val clicks = ArrayList<Click>()
    for (side in Direction.entries) {
        val against = if (onItself) pos else pos.relative(side)
        val state = level.getBlockState(against)
        val shape = state.getShape(level, against)
        if (state.getCollisionShape(level, against).isEmpty || shape.isEmpty) continue
        val face = if (onItself) side else side.opposite
        collectFaceClicks(pos, against, face, shape.bounds(), scaffold, clicks, gives)
    }
    val position = body.player.position()
    return clicks.sortedWith(
        compareBy(
            { it.stand?.let { stand -> scaffold.isCovered(stand) } },
            { it.stand?.let { stand -> scaffold.isOnBuild(stand) } },
            { it.needsScaffold },
            { it.stand?.distanceToSqr(position) ?: -1.0 },
        ),
    )
}

/**
 * Where the eyes of the sneaking player are with its feet at [feet].
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.crouchingEyes(feet: Vec3): Vec3 =
    feet.add(0.0, body.level.mechanics.crouchingEyeHeight.toDouble(), 0.0)

private fun Agent.collectFaceClicks(
    pos: BlockPos,
    against: BlockPos,
    face: Direction,
    bounds: AABB,
    scaffold: Scaffold,
    clicks: MutableList<Click>,
    gives: (Click, ViewRotation) -> Boolean,
) {
    val level = body.level
    fun recordIfValid(point: Vec3, stand: Vec3?): Boolean {
        val eye = crouchingEyes(stand ?: body.player.position())
        val needsScaffold = stand != null && level.getBlockState(BlockPos.containing(stand).below()).canBeReplaced()
        val click = Click(against, face, point, stand, needsScaffold)
        return gives(click, ViewRotation.fromVector(point.subtract(eye))).also { if (it) clicks += click }
    }
    for (point in facePoints(bounds, against, face)) {
        if (canSee(crouchingEyes(body.player.position()), point, against, face)) {
            recordIfValid(point, null)
        }
        for (looking in Direction.Plane.HORIZONTAL) {
            collectStandClicks(pos, against, face, looking, point, scaffold, ::recordIfValid)
        }
    }
}

private fun Agent.collectStandClicks(
    pos: BlockPos,
    against: BlockPos,
    face: Direction,
    looking: Direction,
    point: Vec3,
    scaffold: Scaffold,
    recordIfValid: (Vec3, Vec3?) -> Boolean,
) {
    val center = Vec3.atCenterOf(pos)
    val clock = looking.getClockWise()
    for (distance in 1..3) for (aside in -1..1) {
        val near = center.relative(looking, -distance.toDouble()).relative(clock, aside.toDouble())
        standSpots(near, pos, scaffold)
            .firstOrNull {
                canSee(crouchingEyes(it), point, against, face) && recordIfValid(point, it)
            }
    }
}

/**
 * Points to click on [face] of the outline [bounds] of the block at [against]: its middle and, on a side, its upper
 * and lower half, as slabs and stairs take their half from it; on the top or bottom also beside each edge, as the
 * top of a hopper or a composter is a rim around a hollow. On the outline rather than the block's edge, as a look at
 * the edge of a chest or a hopper passes in front of it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun facePoints(bounds: AABB, against: BlockPos, face: Direction): List<Vec3> {
    fun middle(axis: Direction.Axis) = when (axis) {
        face.axis -> if (face.isPositive) bounds.max(axis) else bounds.min(axis)
        else -> (bounds.min(axis) + bounds.max(axis)) / 2
    }
    val centre = Vec3(
        against.x + middle(Direction.Axis.X),
        against.y + middle(Direction.Axis.Y),
        against.z + middle(Direction.Axis.Z),
    )
    if (face.axis.isVertical) {
        val x = (bounds.maxX - bounds.minX) / 2 - 1.0 / 16
        val z = (bounds.maxZ - bounds.minZ) / 2 - 1.0 / 16
        return listOf(
            centre,
            centre.add(x, 0.0, 0.0),
            centre.add(-x, 0.0, 0.0),
            centre.add(0.0, 0.0, z),
            centre.add(0.0, 0.0, -z),
        )
    }
    val halves = listOf(0.25, -0.25).map { centre.add(0.0, it, 0.0) }
        .filter { it.y - against.y in bounds.minY + 0.05..bounds.maxY - 0.05 }
    return listOf(centre) + halves
}

/**
 * Where the player can stand in the column of [near], lowest first from a little under [pos] up, as the ground is
 * easier to walk to than the top of what is built; never in [pos] itself nor in a liquid, never on a block hollow in
 * the middle such as a composter, and over air only where [scaffold] can fill it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.standSpots(near: Vec3, pos: BlockPos, scaffold: Scaffold): Sequence<Vec3> {
    val level = body.level
    val column = BlockPos.containing(near.x, pos.y.toDouble(), near.z)
    fun isEmpty(at: BlockPos) = level.getBlockState(at).getCollisionShape(level, at).isEmpty
    fun isFree(at: BlockPos) = at != pos && isEmpty(at) && level.getBlockState(at).fluidState.isEmpty
    fun isFooting(at: BlockPos) = level.getBlockState(at).getCollisionShape(level, at).toAabbs()
        .any { it.minX <= 0.5 && it.maxX >= 0.5 && it.minZ <= 0.5 && it.maxZ >= 0.5 && it.maxY >= 0.5 }
    return (-3..2).asSequence()
        .map { column.above(it) }
        .filter {
            isFree(it) && isFree(it.above()) &&
                (isFooting(it.below()) || isEmpty(it.below()) && scaffold.canPlace(it.below()))
        }
        .map(Vec3::atBottomCenterOf)
}

/**
 * Whether a look from [eye] at [point] hits [face] of [against] first, from well in front of the face rather than
 * along it: a click never goes through another block, and one past the edge of the face may miss it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.canSee(eye: Vec3, point: Vec3, against: BlockPos, face: Direction): Boolean =
    eye.subtract(point).dot(face.unitVec3) > 0.2 && body.level.isSeen(eye, point, against, face, body.player)
