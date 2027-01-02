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
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.blockReach
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.ChestType
import net.ccbluex.agent.world.item.ItemStack

/**
 * Whether the block at [pos] is [wanted] as built: placed the same way, clicked the same way and holding the same
 * liquid; for a liquid, its source; air is built where anything replaceable is; any other block while a piston moves
 * it, as a clock of the build may fire.
 *
 * @agent claude-opus-5-5
 */
internal fun isBuilt(level: BlockGetter, pos: BlockPos, wanted: BlockState): Boolean {
    val actual = level.getBlockState(pos)
    if (actual.`is`(Blocks.MOVING_PISTON) && !wanted.isAir) return true
    if (wanted.isAir) return actual.canBeReplaced()
    if (isLiquid(wanted)) return actual.block == wanted.block && actual.fluidState.isSource
    return isPlaced(level, pos, actual, wanted) && actual.usedValues == wanted.usedValues &&
        actual.fluidState.type == wanted.fluidState.type
}

/**
 * Whether [actual] at [pos] is the block of [wanted], placed the same way. Half of a double chest is placed right as
 * a single one while its other half is not there yet.
 *
 * @agent claude-opus-5-5
 */
internal fun isPlaced(level: BlockGetter, pos: BlockPos, actual: BlockState, wanted: BlockState): Boolean {
    if (actual.block != wanted.block) return false
    val type = wanted.getOptionalValue(BlockStateProperties.CHEST_TYPE)
    if (type == null || type == ChestType.SINGLE) return actual.placedValues == wanted.placedValues
    val facing = wanted.getValue(BlockStateProperties.HORIZONTAL_FACING)
    val partner = pos.relative(if (type == ChestType.LEFT) facing.getClockWise() else facing.getCounterClockWise())
    val expected = if (level.getBlockState(partner).block == wanted.block) {
        wanted
    } else {
        wanted.setValue(BlockStateProperties.CHEST_TYPE, ChestType.SINGLE)
    }
    return actual.placedValues == expected.placedValues
}

/**
 * Places the carried block [wanted] at [pos] as it is wanted: from where the player is when a click from there gives
 * it, else from the nearest spots on the side it has to be placed from, up on [scaffold] where the ground shows no
 * face and a spare block is carried. False when no click gives it or none went through.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Agent.place(pos: BlockPos, wanted: BlockState, scaffold: Scaffold): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.of(wanted.block.asItem()))
    if (slot < 0) return false
    scaffold.stepOff(pos)
    val stack = body.player.inventory.getItem(slot).copy()
    val clicks = clicks(pos, scaffold) { click, rotation ->
        predict(stack, click.against, click.face, click.point, rotation)
            ?.let { isPlaced(body.level, pos, it, wanted) } == true
    }
    val usable = if (scaffold.hasSpare()) clicks else clicks.filter { !it.needsScaffold }
    if (usable.size < clicks.size) scaffold.lacking += pos
    for ((stand, group) in usable.groupBy { it.stand }.entries.take(3)) {
        if (group.none { fits(it, pos, scaffold, wanted, stack) }) {
            moveToStand(stand, group, pos, scaffold)
        }
        if (tryGroupClicks(group, pos, scaffold, wanted, stack)) return true
    }
    return false
}

private suspend fun Agent.moveToStand(stand: Vec3?, group: List<Click>, pos: BlockPos, scaffold: Scaffold) {
    if (stand == null) return
    val climbs = stand.y > body.player.y + 1
    if ((group.first().needsScaffold || climbs) && !scaffold.carriesSpare()) {
        scaffold.free(BlockPos.containing(stand).below())
    }
    stepTo(stand, pos, scaffold)
    scaffold.walkTo(stand, 0.2)
}

private suspend fun Agent.tryGroupClicks(
    group: List<Click>,
    pos: BlockPos,
    scaffold: Scaffold,
    wanted: BlockState,
    stack: ItemStack,
): Boolean {
    for (click in group) {
        if (!fits(click, pos, scaffold, wanted, stack)) continue
        val held = body.player.inventory.slotOf(ItemMatch.of(wanted.block.asItem()))
        if (held < 0) return false
        if (placeWith(held, click, pos, wanted, stack)) return true
    }
    return false
}

/**
 * Whether some click places the carried block [wanted] at [pos] as it is wanted, from here or from a spot to stand;
 * false while the neighbours it has to be placed against are missing.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.hasClick(pos: BlockPos, wanted: BlockState, scaffold: Scaffold): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.of(wanted.block.asItem()))
    if (slot < 0) return false
    val stack = body.player.inventory.getItem(slot)
    return clicks(pos, scaffold) { click, rotation ->
        predict(stack, click.against, click.face, click.point, rotation)
            ?.let { isPlaced(body.level, pos, it, wanted) } == true
    }.isNotEmpty()
}

/**
 * Walks onto [stand], closer than `walkNear` goes: from a block off, the player could still stand where the block
 * goes at [pos], on the edge of the layer below. Over air, a spare block from [scaffold] goes under it first.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.stepTo(stand: Vec3, pos: BlockPos, scaffold: Scaffold) {
    val support = BlockPos.containing(stand).below()
    if (body.level.getBlockState(support).canBeReplaced() && !scaffold.put(support)) return
    scaffold.walkTo(stand, 0.8)
    if (body.player.boundingBox.intersects(AABB(pos))) scaffold.walkTo(stand, 0.3)
}

/**
 * Whether [click] made from where the player is now shows and gives [wanted], even when the turn to it ends a little
 * off.
 *
 * @agent claude-opus-5-5
 */
private fun Agent.fits(
    click: Click,
    pos: BlockPos,
    scaffold: Scaffold,
    wanted: BlockState,
    stack: ItemStack,
): Boolean {
    val player = body.player
    val eye = player.position().add(0.0, scaffold.eyeHeight, 0.0)
    if (player.boundingBox.intersects(AABB(pos)) || eye.distanceTo(click.point) > player.blockReach) return false
    if (!canSee(eye, click.point, click.against, click.face)) return false
    val aim = ViewRotation.fromVector(click.point.subtract(eye))
    return floatArrayOf(-8f, 0f, 8f).all { turn ->
        val placed = predict(stack, click.against, click.face, click.point, ViewRotation(aim.yRot + turn, aim.xRot))
        placed != null && isPlaced(body.level, pos, placed, wanted)
    }
}

/**
 * Turns to [click] until the rotation the server has hits its face there, checks that this rotation gives [wanted],
 * and places the block held in inventory [slot] through the navigator, which sends no click through other blocks;
 * true once [pos] holds it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Agent.placeWith(
    slot: Int,
    click: Click,
    pos: BlockPos,
    wanted: BlockState,
    stack: ItemStack,
): Boolean {
    val level = body.level
    if (body.containerMenu != null) body.closeContainer()
    try {
        val hotbar = body.hold(slot)
        var sent: BlockHitResult? = null
        var crouched = 0
        tickUntil { ticks ->
            press(SNEAKING, true)
            crouched = if (body.player.isShiftKeyDown) crouched + 1 else 0
            body.selectHotbarSlot(hotbar)
            sent = sentHit(click.against, click.face)
            if (sent == null || crouched < 2 || !body.player.onGround()) {
                body.look(ViewRotation.fromVector(click.point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            }
            sent != null && crouched >= 2 && body.player.onGround() || ticks >= 20 || !body.player.isAlive
        }
        val hit = sent?.takeIf { crouched >= 2 && body.player.isAlive } ?: return false
        val placed = predict(stack, click.against, click.face, hit.location, body.sentRotation)
        if (placed == null || !isPlaced(body.level, pos, placed, wanted)) return false
        if (!navigator.useItemOn(InteractionHand.MAIN_HAND, hit)) return false
        body.swing(InteractionHand.MAIN_HAND)
        tickConditional(20) {
            press(SNEAKING, true)
            !body.player.isAlive || !level.getBlockState(pos).canBeReplaced()
        }
        return isPlaced(level, pos, level.getBlockState(pos), wanted)
    } finally {
        body.releaseHotbarSlot()
    }
}

/**
 * Whether a block at [cell] would take away every spot to place the carried block [wanted] at [pos] from: each
 * click from there looks through it or stands in it. False when there is none anyway, or the block is not carried.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.wouldShut(cell: BlockPos, pos: BlockPos, wanted: BlockState, scaffold: Scaffold): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.of(wanted.block.asItem()))
    if (slot < 0) return false
    val stack = body.player.inventory.getItem(slot)
    val clicks = clicks(pos, scaffold) { click, rotation ->
        click.stand != null &&
            predict(stack, click.against, click.face, click.point, rotation)
                ?.let { isPlaced(body.level, pos, it, wanted) } == true
    }
    if (clicks.isEmpty()) return false
    val box = AABB(cell)
    val player = body.player
    return clicks.all { click ->
        val feet = click.stand ?: return@all true
        box.clip(feet.add(0.0, scaffold.eyeHeight, 0.0), click.point) != null ||
            player.boundingBox.move(feet.subtract(player.position())).intersects(box)
    }
}

/**
 * The block [stack] places with a click on [face] of [against] at [point] while looking with [rotation]; null when
 * it places none.
 *
 * @agent claude-opus-5-5
 */
private fun Agent.predict(
    stack: ItemStack,
    against: BlockPos,
    face: Direction,
    point: Vec3,
    rotation: ViewRotation,
): BlockState? = body.level.placedState(stack, BlockHitResult(point, face, against, false), rotation)

private val SNEAKING = Input(false, false, false, false, false, true, false)
