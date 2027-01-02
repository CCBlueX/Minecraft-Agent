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
import net.ccbluex.agent.navigation.isSeen
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.blockReach
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

/**
 * Pours the liquid of [wanted] at [pos] from a bucket: on a face of the placed block there when it holds water, else
 * on a face of a solid neighbour that shows through the empty cell, as the bucket empties in front of the face it
 * looks at, from a spot clear of where the liquid runs at first, up on [scaffold] if need be. True once the liquid is
 * there.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.pour(pos: BlockPos, wanted: BlockState, scaffold: Scaffold): Boolean {
    val level = body.level
    val fluid = wanted.fluidState.type
    if (fluid == Fluid.EMPTY || fluid == Fluid.WATER && level.environment(pos).waterEvaporates) return false
    val bucket = ItemMatch.of(if (fluid == Fluid.LAVA) Items.LAVA_BUCKET else Items.WATER_BUCKET)
    val into = !isLiquid(wanted)
    val wet = if (into) {
        emptyList()
    } else {
        (Direction.entries - Direction.UP).map(pos::relative).filter { level.getBlockState(it).canBeReplaced() } + pos
    }
    fun isDry(feet: Vec3): Boolean {
        val box = body.player.boundingBox.move(feet.subtract(body.player.position()))
        return wet.none { box.intersects(AABB(it)) }
    }
    val clicks = clicks(pos, scaffold, into) { click, _ ->
        val holds = fluid == Fluid.WATER &&
            level.getBlockState(click.against).hasProperty(BlockStateProperties.WATERLOGGED)
        (into || !holds) && isDry(click.stand ?: body.player.position())
    }
    val usable = if (scaffold.hasSpare()) clicks else clicks.filter { !it.needsScaffold }
    for ((stand, group) in usable.groupBy { it.stand }.entries.take(3)) {
        if (pourAtStand(stand, group, pos, scaffold, bucket, wanted, fluid, ::isDry)) return true
    }
    return isBuilt(level, pos, wanted)
}

/**
 * @agent gemini-4-neon
 */
private suspend fun Agent.pourAtStand(
    stand: Vec3?,
    group: List<Click>,
    pos: BlockPos,
    scaffold: Scaffold,
    bucket: ItemMatch,
    wanted: BlockState,
    fluid: Fluid,
    isDry: (Vec3) -> Boolean,
): Boolean {
    if (stand != null) {
        if (group.first().needsScaffold && !scaffold.carriesSpare()) {
            scaffold.free(BlockPos.containing(stand).below())
        }
        stepTo(stand, pos, scaffold)
    }
    return isDry(body.player.position()) && tryPourGroup(group, bucket, pos, wanted, fluid)
}

private suspend fun Agent.tryPourGroup(
    group: List<Click>,
    bucket: ItemMatch,
    pos: BlockPos,
    wanted: BlockState,
    fluid: Fluid,
): Boolean {
    val level = body.level
    for (click in group) {
        val eye = body.player.eyePosition
        val seen = eye.distanceTo(click.point) <= body.player.blockReach &&
            level.isSeen(eye, click.point, click.against, click.face, body.player)
        if (!seen) continue
        if (pourOn(bucket, click.against, click.face, pos, wanted)) {
            if (fluid == Fluid.LAVA) awaitSettled(pos)
            return true
        }
    }
    return false
}

/**
 * Ticks until the lava poured at [pos] stops spreading, a block every 30 ticks, as a walk plans over the cells it has
 * yet to reach and runs into it there.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Agent.awaitSettled(pos: BlockPos) {
    val level = body.level
    fun lava() = BlockPos.betweenClosed(pos.offset(-4, -4, -4), pos.offset(4, 0, 4))
        .count { level.getBlockState(it).fluidState.type == Fluid.LAVA }
    var count = lava()
    var still = 0
    tickUntil { ticks ->
        val now = lava()
        still = if (now == count) still + 1 else 0
        count = now
        still >= 40 || ticks >= 200 || !body.player.isAlive
    }
}

/**
 * Empties the bucket [bucket] at [face] of [against], or at any face of it in sight for null; true once [wanted]
 * stands at [pos].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Agent.pourOn(
    bucket: ItemMatch,
    against: BlockPos,
    face: Direction?,
    pos: BlockPos,
    wanted: BlockState,
): Boolean {
    val level = body.level
    val slot = body.player.inventory.slotOf(bucket)
    if (slot < 0) return false
    try {
        val hotbar = body.hold(slot)
        var standing = 0
        tickUntil { ticks ->
            takeMovement()
            body.selectHotbarSlot(hotbar)
            standing = if (body.player.isShiftKeyDown) 0 else standing + 1
            standing >= 2 || ticks >= 10 || !body.player.isAlive
        }
        val hit = aimAt(against, face, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        body.useItem(InteractionHand.MAIN_HAND)
        tickConditional(20) {
            takeMovement()
            !body.player.isAlive || isBuilt(level, pos, wanted)
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return isBuilt(level, pos, wanted)
}
