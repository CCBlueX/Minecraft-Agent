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
import net.ccbluex.agent.math.awayFrom
import net.ccbluex.agent.math.rotationTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.isPassable
import net.ccbluex.agent.world.isStandable
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val MACE_HEIGHT = 1.5
private val COVER_BLOCKS: Set<Item> = setOf(
    Items.OBSIDIAN, Items.COBBLED_DEEPSLATE, Items.BLACKSTONE, Items.COBBLESTONE, Items.END_STONE,
)

/**
 * @agent gemini-4-neon
 */
internal enum class HazardKind {
    END_CRYSTAL,
    RESPAWN_ANCHOR,
    MACE_DROP,
}

/**
 * A burst of damage about to come from [origin], which a block at [cover] is to stop.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Hazard(
    val kind: HazardKind,
    val origin: Vec3,
    val cover: BlockPos? = null,
    val raisesShield: Boolean = false,
    val climbs: Boolean = false,
)

/**
 * @agent claude-opus-5-6
 */
internal val BlockState.isChargedAnchor: Boolean
    get() = `is`(Blocks.RESPAWN_ANCHOR) && (getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) ?: 0) > 0

/**
 * Finds crystals, anchors and mace dives and gets the bot away from them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Hazards(private val session: Session) {
    private val agent = session.agent
    private val body get() = agent.body
    private val player get() = body.player
    private val level get() = body.level

    fun find(threat: Player?): Hazard? =
        findCrystal() ?: threat?.let(::findCrystalSetup) ?: findAnchor(threat) ?: findMaceDive()

    private fun findCrystal(): Hazard? {
        val crystal = level
            .getEntitiesOfClass(EndCrystal::class.java, player.boundingBox.inflate(6.5)) { it.isAlive }
            .minByOrNull { it.distanceTo(player) } ?: return null
        val origin = crystal.position()
        return Hazard(HazardKind.END_CRYSTAL, origin, coverFrom(origin), climbs = player.y <= crystal.y + 0.5)
    }

    private fun findCrystalSetup(threat: Player): Hazard? {
        val isSettingUp = threat.mainHandItem.`is`(Items.END_CRYSTAL) ||
            threat.offhandItem.`is`(Items.END_CRYSTAL) || threat.mainHandItem.`is`(Items.OBSIDIAN)
        if (!isSettingUp || player.distanceTo(threat) > 7.0) return null
        val base = level.nearestBlock(player.blockPosition(), radius = 3, heights = 0..2) { _, state ->
            state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK)
        } ?: return Hazard(HazardKind.END_CRYSTAL, threat.position())
        val origin = Vec3.atCenterOf(base.above())
        return Hazard(HazardKind.END_CRYSTAL, origin, coverFrom(origin), climbs = player.y <= base.y + 1.0)
    }

    private fun findAnchor(threat: Player?): Hazard? {
        if (level.dimension() == Level.NETHER) return null
        val charger = threat?.takeIf {
            it.mainHandItem.`is`(Items.GLOWSTONE) || it.offhandItem.`is`(Items.GLOWSTONE)
        }
        val anchor = level.nearestBlock(player.blockPosition(), 5, heights = -2..3) { pos, state ->
            state.isChargedAnchor || state.`is`(Blocks.RESPAWN_ANCHOR) &&
                charger != null && pos.closerToCenterThan(charger.position(), 6.0)
        } ?: return null
        val origin = Vec3.atCenterOf(anchor)
        return Hazard(HazardKind.RESPAWN_ANCHOR, origin, coverFrom(origin))
    }

    private fun findMaceDive(): Hazard? {
        val diver = session.opponents.firstOrNull(::isDiving) ?: return null
        val hasShield = !player.cooldowns.isOnCooldown(Items.SHIELD) && player.inventory.countItem(Items.SHIELD) > 0
        return Hazard(HazardKind.MACE_DROP, diver.position(), raisesShield = hasShield)
    }

    private fun isDiving(opponent: Player): Boolean {
        val offset = opponent.position().subtract(player.position())
        if (opponent.onGround() || offset.y < MACE_HEIGHT || offset.horizontalDistance() > 10.0) return false
        return opponent.deltaMovement.y <= -0.15 || opponent.fallDistance >= MACE_HEIGHT ||
            opponent.mainHandItem.`is`(Items.MACE)
    }

    /**
     * Where a block at the feet stops a blast from [origin]; null when none is needed or can be placed.
     */
    private fun coverFrom(origin: Vec3): BlockPos? {
        if (origin.y < player.y - 0.6 || !isExposedTo(origin) || coverSlot() < 0) return null
        val dx = origin.x - player.x
        val dz = origin.z - player.z
        val alongX = if (dx >= 0.0) Direction.EAST else Direction.WEST
        val alongZ = if (dz >= 0.0) Direction.SOUTH else Direction.NORTH
        val (first, second) = if (abs(dx) >= abs(dz)) alongX to alongZ else alongZ to alongX
        val front = player.blockPosition().relative(first)
        val isStraight = abs(dx) < 0.25 || abs(dz) < 0.25
        val sides = if (isStraight) {
            emptyList()
        } else {
            listOf(player.blockPosition().relative(second), front.relative(second))
        }
        return (listOf(front) + sides).firstOrNull(::canCover)
    }

    /**
     * Whether a blast from [origin] reaches the feet.
     */
    fun isExposedTo(origin: Vec3): Boolean {
        val feet = player.position().add(0.0, 0.25, 0.0)
        val distance = origin.distanceTo(feet)
        if (distance <= 0.7) return true
        val context = ClipContext(origin.lerp(feet, 0.6 / distance), feet, ClipContext.Block.COLLIDER, player)
        return level.clip(context).type != HitResult.Type.BLOCK
    }

    private fun canCover(pos: BlockPos): Boolean {
        val box = AABB(pos)
        return session.senses.canModify(pos) && level.getBlockState(pos).canBeReplaced() &&
            !player.boundingBox.intersects(box) &&
            level.getEntitiesOfClass(EndCrystal::class.java, box) { it.isAlive }.isEmpty() &&
            sideToClick(pos) != null
    }

    private fun sideToClick(pos: BlockPos): Direction? =
        (listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL).firstOrNull {
            val against = pos.relative(it)
            !level.isPassable(against) && agent.seenPoint(against, it.opposite) != null
        }

    /** @agent claude-opus-5-6 */
    private fun coverSlot(): Int {
        val inventory = player.inventory
        return inventory.stacks.withIndex().filter { it.value.item in COVER_BLOCKS }
            .maxByOrNull { it.value.item.block?.explosionResistance ?: 0f }?.index
            ?: inventory.slotOf(::isBuildingBlock)
    }

    /**
     * One tick of getting away from [hazard]; true when it placed a block against the blast.
     */
    fun evade(hazard: Hazard): Boolean {
        agent.skills.fight?.disengage()
        if (!hazard.raisesShield || !player.offhandItem.`is`(Items.SHIELD)) session.equipTotem()
        if (hazard.raisesShield) {
            raiseShield(hazard.origin)
        } else if (body.isUsingItem && player.useItem.`is`(Items.SHIELD)) {
            body.releaseUsingItem()
        }
        val isCovered = hazard.cover?.let(::placeCover) == true
        val perch = if (hazard.climbs) findPerch(hazard.origin) else null
        agent.walkTo(perch ?: player.position().add(wayFrom(hazard).scale(8.0)), 1.0)
        if (hazard.climbs && player.onGround()) body.press(runForward(jump = true), exact = false)
        return isCovered
    }

    private fun wayFrom(hazard: Hazard): Vec3 {
        val away = player.position().awayFrom(hazard.origin)
        return if (hazard.kind == HazardKind.MACE_DROP) away.add(-away.z, 0.0, away.x).normalize() else away
    }

    private fun findPerch(origin: Vec3): Vec3? {
        val feet = player.blockPosition()
        return cells(feet.offset(-3, 1, -3), feet.offset(3, 2, 3))
            .filter(level::isStandable)
            .maxByOrNull { Vec3.atBottomCenterOf(it).distanceTo(origin) + (it.y - feet.y) * 2.5 }
            ?.let(Vec3::atBottomCenterOf)
    }

    private fun raiseShield(origin: Vec3) {
        body.look(player.eyePosition.rotationTo(origin), LookPurpose.AIM)
        val isInOffhand = player.offhandItem.`is`(Items.SHIELD)
        val slot = player.usableSlot(Items.SHIELD)
        if (!isInOffhand && slot < 0) return
        if (!isInOffhand) body.hold(slot)
        body.startUsingItem(if (isInOffhand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND)
    }

    /**
     * Turns to place a block at [pos] and places it once the server has the look.
     */
    private fun placeCover(pos: BlockPos): Boolean {
        val slot = coverSlot()
        if (slot < 0 || !level.getBlockState(pos).canBeReplaced()) return false
        val side = sideToClick(pos) ?: return false
        val against = pos.relative(side)
        val point = agent.seenPoint(against, side.opposite) ?: return false
        body.hold(slot)
        body.look(player.eyePosition.rotationTo(point), LookPurpose.STEER)
        val hit = agent.sentHit(against, side.opposite) ?: return false
        val isPlaced = agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        if (isPlaced) body.swing(InteractionHand.MAIN_HAND)
        return isPlaced
    }
}
