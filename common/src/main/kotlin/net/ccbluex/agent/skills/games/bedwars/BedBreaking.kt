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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private const val DIG_REACH = 4.5
private const val RAY_STEP = 0.2
private const val GIVE_UP_TICKS = 400
private const val OBSIDIAN_GIVE_UP_TICKS = 1200

private val SHEARS = ItemMatch.of(Items.SHEARS)
private val AXE = ItemMatch.tag(ItemTags.AXES)
private val PICKAXE = ItemMatch.tag(ItemTags.PICKAXES)

/**
 * The bed, or the first block between the agent's eyes and it that covers it: one placed in the round, or one of
 * the kinds shops sell for covers, as a cover placed before its chunk came in is not known as placed. Map blocks are
 * never the target, nor a block that would not break, nor the agent's own bed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.digTarget(bed: BlockPos): BlockPos {
    val eye = eyes()
    val own = team.bed?.let { bedHalves(level, it) }.orEmpty()
    val halves = bedHalves(level, bed).filter { isBed(level, it) }.ifEmpty { listOf(bed) }
    var bestTarget = bed
    var bestCost = Int.MAX_VALUE
    var bestDist = Double.MAX_VALUE
    for (half in halves) {
        val hit = rayTarget(eye, half, own)
        val cost = coverRank(hit)
        val dist = eye.distanceToSqr(Vec3.atCenterOf(hit))
        if (cost < bestCost || cost == bestCost && dist < bestDist) {
            bestTarget = hit
            bestCost = cost
            bestDist = dist
        }
    }
    return bestTarget
}

private fun Activities.rayTarget(eye: Vec3, half: BlockPos, own: List<BlockPos>): BlockPos {
    val way = Vec3.atCenterOf(half).subtract(eye)
    val length = way.length()
    if (length < 1e-4) return half
    val direction = way.scale(1.0 / length)
    var step = 0.0
    while (step < length) {
        val pos = BlockPos.containing(eye.add(direction.scale(step)))
        step += RAY_STEP
        val state = level.getBlockState(pos)
        if (pos in own || pos in unbreakable && !state.`is`(Blocks.OBSIDIAN)) continue
        if (isBed(level, pos)) return pos
        if (isSolid(level, pos) && (senses.isPlayerPlaced(pos) || isCoverBlock(state.block))) {
            return pos
        }
    }
    return half
}

private fun Activities.coverRank(pos: BlockPos): Int {
    val state = level.getBlockState(pos)
    return when {
        isBed(level, pos) -> 0
        state.`is`(BlockTags.WOOL) -> 1
        state.`is`(BlockTags.PLANKS) || state.`is`(BlockTags.LOGS) -> 2
        state.block.id.endsWith("end_stone") -> 3
        state.`is`(Blocks.OBSIDIAN) -> 5
        else -> 2
    }
}

/**
 * Digs [pos] with the right tool from where it stands, walking up to it first when out of reach. A block still
 * standing after [GIVE_UP_TICKS] of digging (or [OBSIDIAN_GIVE_UP_TICKS] for obsidian) is given up on; obsidian is
 * never marked [unbreakable] so the bed is not dug through it. False while no face of [pos] can be seen or an
 * inventory swap waits to stand still.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.dig(pos: BlockPos): Boolean {
    val centre = Vec3.atCenterOf(pos)
    if (eyes().distanceTo(centre) > DIG_REACH) {
        stopDigging()
        travel.walk(agent, Vec3.atBottomCenterOf(pos), 2.0)
        return true
    }
    agent.takeMovement()
    val tool = tool(pos)
    if (tool >= Inventory.SELECTION_SIZE && !agent.navigator.canClickInventory) {
        stopDigging()
        return false
    }
    look(agent.seenPoint(pos, null) ?: centre)
    val face = agent.sentHit(pos, null)?.direction
    if (pos != digging) {
        return startDigging(pos, tool, face)
    }
    return continueDigging(pos, face)
}

/**
 * @agent gemini-4-neon
 */
private fun Activities.startDigging(pos: BlockPos, tool: Int, face: Direction?): Boolean {
    stopDigging()
    val body = agent.body
    diggingHotbar = if (tool >= 0) body.hold(tool) else -1.also { body.releaseHotbarSlot() }
    if (face == null) return false
    digging = pos
    diggingSince = tick
    agent.navigator.startDestroy(pos, face)
    return true
}

/**
 * @agent gemini-4-neon
 */
private fun Activities.continueDigging(pos: BlockPos, face: Direction?): Boolean {
    if (diggingHotbar >= 0) agent.body.selectHotbarSlot(diggingHotbar)
    val isObsidian = level.getBlockState(pos).`is`(Blocks.OBSIDIAN)
    val limit = if (isObsidian) OBSIDIAN_GIVE_UP_TICKS else GIVE_UP_TICKS
    if (tick - diggingSince > limit && !isBed(level, pos)) {
        agent.logger.debug("Gave up digging {}", pos)
        if (!isObsidian) unbreakable += pos
        stopDigging()
        return false
    }
    if (face == null) return false
    agent.navigator.continueDestroy(pos, face)
    return true
}

/**
 * Shears for wool, an axe for wood, else a pickaxe; -1 for none.
 *
 * @agent claude-opus-5-5
 */
private fun Activities.tool(pos: BlockPos): Int {
    val state = level.getBlockState(pos)
    if (state.`is`(BlockTags.WOOL)) slotOf(SHEARS).takeIf { it >= 0 }?.let { return it }
    if (state.`is`(BlockTags.PLANKS) || state.`is`(BlockTags.LOGS)) slotOf(AXE).takeIf { it >= 0 }?.let { return it }
    return slotOf(PICKAXE)
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.stopDigging() {
    if (digging != null) {
        digging = null
        agent.body.stopDestroy()
    }
    if (diggingHotbar >= 0) {
        diggingHotbar = -1
        agent.body.releaseHotbarSlot()
    }
}
