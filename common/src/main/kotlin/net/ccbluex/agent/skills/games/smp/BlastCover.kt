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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * Foot-level blast-cover block selection and placement against end crystals and charged respawn anchors, routing
 * every click through [net.ccbluex.agent.navigation.Navigator.useItemOn] and block-sight verification.
 *
 * @agent gemini-4-neon
 */
internal object BlastCover {

    private val PRIORITY: List<Item> = listOf(
        Items.OBSIDIAN,
        Items.COBBLED_DEEPSLATE,
        Items.BLACKSTONE,
        Items.COBBLESTONE,
        Items.END_STONE,
    )

    fun findCoverPos(agent: Agent, senses: Senses, hazardOrigin: Vec3): BlockPos? {
        val player = agent.body.player
        val level = agent.body.level
        if (hazardOrigin.y < player.y - 0.6) return null
        if (!isFeetExposed(level, player, hazardOrigin)) return null
        if (findBlockSlot(player) < 0) return null
        val feet = player.blockPosition()
        val dx = hazardOrigin.x - player.x
        val dz = hazardOrigin.z - player.z
        val primary = dominantHorizontal(dx, dz)
        val secondary = secondaryHorizontal(dx, dz)
        val candidates = listOfNotNull(
            feet.relative(primary),
            secondary?.let { feet.relative(it) },
            secondary?.let { feet.relative(primary).relative(it) },
        ).distinct()
        return candidates.firstOrNull { canPlaceAt(agent, senses, it) }
    }

    fun tryPlace(agent: Agent, coverPos: BlockPos): Boolean {
        val level = agent.body.level
        val player = agent.body.player
        val slot = if (level.getBlockState(coverPos).canBeReplaced()) findBlockSlot(player) else -1
        val support = if (slot >= 0) findSupport(agent, coverPos) else null
        val point = support?.let { (against, face) -> agent.seenPoint(against, face) } ?: return false
        val (against, face) = support
        val hotbar = agent.body.hold(slot)
        agent.body.selectHotbarSlot(hotbar)
        agent.body.look(ViewRotation.fromVector(point.subtract(player.eyePosition)), LookPurpose.STEER)
        val hit = agent.sentHit(against, face) ?: return false
        val placed = agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        if (placed) agent.body.swing(InteractionHand.MAIN_HAND)
        return placed
    }

    fun isFeetExposed(level: Level, player: Player, hazardOrigin: Vec3): Boolean {
        val feetSample = player.position().add(0.0, 0.25, 0.0)
        val delta = feetSample.subtract(hazardOrigin)
        val dist = delta.length()
        if (dist <= 0.7) return true
        val start = hazardOrigin.add(delta.scale(0.6 / dist))
        val hit = level.clip(ClipContext(start, feetSample, ClipContext.Block.COLLIDER, player))
        return hit.type != HitResult.Type.BLOCK
    }

    private fun canPlaceAt(agent: Agent, senses: Senses, pos: BlockPos): Boolean {
        val level = agent.body.level
        val player = agent.body.player
        if (!senses.canModify(pos) || !level.getBlockState(pos).canBeReplaced()) return false
        val box = AABB(pos)
        if (player.boundingBox.intersects(box)) return false
        if (level.getEntitiesOfClass(EndCrystal::class.java, box) { it.isAlive }.isNotEmpty()) return false
        return findSupport(agent, pos) != null
    }

    private fun findSupport(agent: Agent, pos: BlockPos): Pair<BlockPos, Direction>? {
        val level = agent.body.level
        val supports = listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL
        for (dir in supports) {
            val against = pos.relative(dir)
            if (level.getBlockState(against).getCollisionShape(level, against).isEmpty) continue
            val face = dir.opposite
            if (agent.seenPoint(against, face) != null) return against to face
        }
        return null
    }

    private fun findBlockSlot(player: Player): Int {
        val inv = player.inventory
        for (preferred in PRIORITY) {
            val slot = inv.slotOf(ItemMatch.of(preferred))
            if (slot >= 0) return slot
        }
        return (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(inv.getItem(it)) } ?: -1
    }

    private fun dominantHorizontal(dx: Double, dz: Double): Direction =
        if (abs(dx) >= abs(dz)) {
            if (dx >= 0.0) Direction.EAST else Direction.WEST
        } else {
            if (dz >= 0.0) Direction.SOUTH else Direction.NORTH
        }

    private fun secondaryHorizontal(dx: Double, dz: Double): Direction? = when {
        abs(dx) < 0.25 || abs(dz) < 0.25 -> null
        abs(dx) >= abs(dz) -> if (dz >= 0.0) Direction.SOUTH else Direction.NORTH
        else -> if (dx >= 0.0) Direction.EAST else Direction.WEST
    }
}
