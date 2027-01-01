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

package net.ccbluex.agent.skills.stronghold

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.buildingBlockSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.digShaft
import net.ccbluex.agent.skills.gather.mayBreak
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Silverfish
import java.util.function.Predicate

private const val MIN_STRONGHOLD_SIGNATURE = 2

/**
 * Tells a stronghold by its blocks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StrongholdBlocks {

    private val SIGNATURE: Set<Block> = setOf(
        Blocks.STONE_BRICKS,
        Blocks.MOSSY_STONE_BRICKS,
        Blocks.CRACKED_STONE_BRICKS,
        Blocks.IRON_BARS,
        Blocks.IRON_DOOR,
        Blocks.END_PORTAL_FRAME,
        Blocks.END_PORTAL,
    )

    /**
     * Whether [state] is a stronghold architectural block.
     */
    @JvmStatic
    public fun isStrongholdBlock(state: BlockState): Boolean = state.block in SIGNATURE

    /**
     * Detects stronghold blocks within [radius] horizontally and [depth] vertically of [center]; returns the nearest
     * stronghold block when at least two signature blocks (or any end portal frame) are present.
     */
    @JvmStatic
    @JvmOverloads
    public fun detectStronghold(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 5,
        depth: Int = 4,
    ): BlockPos? {
        val hits = level.nearestBlocks(center, radius, depth, 8) { _, state -> isStrongholdBlock(state) }
        val frame = hits.firstOrNull { level.getBlockState(it).`is`(Blocks.END_PORTAL_FRAME) }
        if (frame != null) return frame
        return hits.firstOrNull().takeIf { hits.size >= MIN_STRONGHOLD_SIGNATURE }
    }
}

/**
 * Digs a shaft down until it stands in a stronghold or at [targetY]; where it stands then, or null when the ground
 * below was not safe to dig.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.digDownToStronghold(targetY: Int = -32): BlockPos? {
    val mayOpen = Predicate<BlockPos> {
        mayBreak(it) || StrongholdBlocks.isStrongholdBlock(body.level.getBlockState(it))
    }
    digShaft(body.player.blockY - targetY, mayOpen) { enteredStrongholdAt(body.level, it) == null }
    val feet = body.player.blockPosition()
    return enteredStrongholdAt(body.level, feet) ?: feet.takeIf { it.y <= targetY }
}

private fun enteredStrongholdAt(level: BlockGetter, feet: BlockPos): BlockPos? {
    val hit = StrongholdBlocks.detectStronghold(level, feet, radius = 3, depth = 1) ?: return null
    val openNeighbors = Direction.Plane.HORIZONTAL.count { dir ->
        val side = feet.relative(dir)
        level.getBlockState(side).getCollisionShape(level, side).isEmpty &&
            level.getBlockState(side.above()).getCollisionShape(level, side.above()).isEmpty
    }
    return hit.takeIf { openNeighbors >= 2 }
}

/**
 * Explores stronghold corridors using weighted depth-first search following Java Edition `FiveCrossing` branch order
 * (`forward -> leftLow -> leftHigh -> rightLow -> rightHigh`) with dead-end pruning and live portal-room scanning;
 * null when [maxVisited] branches or [timeoutTicks] elapse without finding frames.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.searchStrongholdForPortalRoom(
    maxVisited: Int = 24,
    stepSize: Int = 5,
    timeoutTicks: Int = 2400,
): EndPortalRoom? = searchStrongholdWeightedDfs(maxVisited, stepSize, timeoutTicks)

/**
 * Neutralizes the silverfish spawner inside stronghold portal [room] so silverfish cannot knock the player into the
 * portal lava: clears immediate silverfish, breaks the [Blocks.SPAWNER] when carrying a pickaxe and [breakSpawner] is
 * true, or boxes it off with building blocks otherwise. Returns true when no active unblocked spawner remains.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.neutralizePortalRoomSpawner(
    room: EndPortalRoom,
    breakSpawner: Boolean = true,
): Boolean {
    clearNearbySilverfish()
    val spawner = body.level.nearestBlocks(room.center, 10, 4, 1) { _, state ->
        state.`is`(Blocks.SPAWNER)
    }.firstOrNull() ?: return true
    if (breakSpawner && pickaxeTier() >= 1 && dig(spawner, forDrops = false)) {
        clearNearbySilverfish()
        return true
    }
    val encased = encaseSpawner(spawner)
    clearNearbySilverfish()
    return encased
}

/**
 * Full stronghold portal room sequence: locates the portal room (via corridor BFS if not immediately visible),
 * neutralizes the silverfish spawner, fills missing end portal frames with eyes of ender, and enters The End.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.prepareAndEnterEndPortal(
    radius: Int = 32,
    timeoutTicks: Int = 120,
): Boolean {
    val room = findEndPortalRoom(radius) ?: searchStrongholdForPortalRoom() ?: return false
    neutralizePortalRoomSpawner(room)
    return enterEndPortal(radius, timeoutTicks)
}

private suspend fun Agent.encaseSpawner(spawner: BlockPos): Boolean {
    val cover = Direction.Plane.HORIZONTAL.map { spawner.relative(it) } + spawner.above()
    var blocked = 0
    for (cell in cover) {
        if (!body.level.getBlockState(cell).canBeReplaced()) {
            blocked++
            continue
        }
        val slot = body.player.inventory.buildingBlockSlot()
            ?: break
        if (placeBlock(slot, cell)) blocked++
    }
    return blocked >= 4
}

private suspend fun Agent.clearNearbySilverfish() {
    val player = body.player
    val fish = body.level.getEntitiesOfClass(Silverfish::class.java, player.boundingBox.inflate(6.0)) {
        it.isAlive && !it.isDeadOrDying
    }
    if (fish.isEmpty()) return
    val weapon = player.inventory.bestSlot(GearScore::weaponScore)
    try {
        val hotbar = if (weapon >= 0) hold(weapon) else -1
        for (target in fish) engageSilverfish(target, hotbar)
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.engageSilverfish(target: Silverfish, hotbar: Int) {
    val player = body.player
    tickConditional(30) {
        if (!target.isAlive || !player.isAlive) return@tickConditional true
        if (hotbar >= 0) body.selectHotbarSlot(hotbar)
        val aim = ViewRotation.fromVector(target.boundingBox.center.subtract(player.eyePosition))
        body.look(aim, LookPurpose.AIM)
        strikeOrCloseIn(target)
        false
    }
}

private fun Agent.strikeOrCloseIn(target: Silverfish) {
    if (body.player.distanceTo(target) <= body.maxAttackReach) {
        takeMovement()
        if (body.attackStrength >= 0.9f) body.attack(target)
    } else {
        walkTo(target.position(), 1.8)
    }
}
