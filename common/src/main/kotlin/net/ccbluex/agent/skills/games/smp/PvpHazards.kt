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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Detection and tick-level evasion for modern SMP burst threats: end crystals / obsidian foot traps, charged respawn
 * anchors outside the Nether and airborne mace divers.
 *
 * @agent gemini-4-neon
 */
internal object PvpHazards {

    private const val CRYSTAL_RANGE = 6.5
    private const val CRYSTAL_ITEM_RANGE = 7.0
    private const val ANCHOR_RANGE = 5
    private const val MACE_HORIZONTAL_RANGE = 10.0
    private const val MACE_HEIGHT_ADVANTAGE = 1.5
    private const val MACE_FALL_VELOCITY = -0.15
    private const val EVADE_DISTANCE = 8.0

    fun detect(agent: Agent, senses: Senses, threat: Player?): CombatDecision.EvadeHazard? =
        detectEndCrystal(agent, senses, threat)
            ?: detectRespawnAnchor(agent, senses, threat)
            ?: detectMaceDrop(agent, senses, threat)

    fun evade(agent: Agent, hazard: CombatDecision.EvadeHazard): Boolean {
        val player = agent.body.player
        val escapeDir = escapeDirection(player.position(), hazard)
        if (hazard.raiseShield) {
            tryRaiseShield(agent, hazard.origin)
        } else if (agent.body.isUsingItem && player.useItem.`is`(Items.SHIELD)) {
            agent.body.releaseUsingItem()
        }
        val coverPlaced = hazard.coverPos?.let { BlastCover.tryPlace(agent, it) } == true
        val target = if (hazard.elevate) {
            elevatedEscapeTarget(agent, hazard.origin, escapeDir)
        } else {
            player.position().add(escapeDir.scale(EVADE_DISTANCE))
        }
        agent.walkTo(target, 1.0)
        if (hazard.elevate && player.onGround()) {
            agent.body.press(
                Input(
                    forward = true,
                    backward = false,
                    left = false,
                    right = false,
                    jump = true,
                    shift = false,
                    sprint = true,
                ),
                exact = false,
            )
        }
        return coverPlaced
    }

    private fun detectEndCrystal(agent: Agent, senses: Senses, threat: Player?): CombatDecision.EvadeHazard? {
        val player = agent.body.player
        val level = agent.body.level
        val crystal = level.getEntitiesOfClass(
            EndCrystal::class.java,
            player.boundingBox.inflate(CRYSTAL_RANGE),
        ) { it.isAlive }.minByOrNull { it.distanceTo(player) }
        if (crystal != null) {
            val elevate = player.y <= crystal.y + 0.5
            val cover = BlastCover.findCoverPos(agent, senses, crystal.position())
            return CombatDecision.EvadeHazard(
                hazard = HazardKind.END_CRYSTAL,
                origin = crystal.position(),
                raiseShield = false,
                elevate = elevate,
                coverPos = cover,
            )
        }
        return detectCrystalSetup(agent, senses, threat)
    }

    private fun detectCrystalSetup(agent: Agent, senses: Senses, threat: Player?): CombatDecision.EvadeHazard? {
        val enemy = threat ?: return null
        val player = agent.body.player
        if (player.distanceTo(enemy) > CRYSTAL_ITEM_RANGE) return null
        val holdingCrystalKit = enemy.mainHandItem.`is`(Items.END_CRYSTAL) ||
            enemy.offhandItem.`is`(Items.END_CRYSTAL) ||
            enemy.mainHandItem.`is`(Items.OBSIDIAN)
        if (!holdingCrystalKit) return null
        val feet = player.blockPosition()
        val obsidian = findNearbyBlock(feet, radius = 3, yMin = 0, yMax = 2) { pos ->
            val state = agent.body.level.getBlockState(pos)
            state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK)
        }
        val origin = obsidian?.let { Vec3.atCenterOf(it.above()) } ?: enemy.position()
        val elevate = obsidian != null && player.y <= obsidian.y + 1.0
        val cover = obsidian?.let { BlastCover.findCoverPos(agent, senses, origin) }
        return CombatDecision.EvadeHazard(
            hazard = HazardKind.END_CRYSTAL,
            origin = origin,
            raiseShield = false,
            elevate = elevate,
            coverPos = cover,
        )
    }

    private fun detectRespawnAnchor(agent: Agent, senses: Senses, threat: Player?): CombatDecision.EvadeHazard? {
        val level = agent.body.level
        if (level.dimension() == Level.NETHER) return null
        val feet = agent.body.player.blockPosition()
        val enemyHasGlowstone = threat != null &&
            (threat.mainHandItem.`is`(Items.GLOWSTONE) || threat.offhandItem.`is`(Items.GLOWSTONE))
        val anchor = findNearbyBlock(feet, radius = ANCHOR_RANGE, yMin = -2, yMax = 3) { pos ->
            val state = level.getBlockState(pos)
            if (!state.`is`(Blocks.RESPAWN_ANCHOR)) return@findNearbyBlock false
            val charges = state.getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) ?: 0
            charges > 0 || (enemyHasGlowstone && pos.closerToCenterThan(threat.position(), 6.0))
        } ?: return null
        val origin = Vec3.atCenterOf(anchor)
        return CombatDecision.EvadeHazard(
            hazard = HazardKind.RESPAWN_ANCHOR,
            origin = origin,
            raiseShield = false,
            elevate = false,
            coverPos = BlastCover.findCoverPos(agent, senses, origin),
        )
    }

    private fun detectMaceDrop(agent: Agent, senses: Senses, threat: Player?): CombatDecision.EvadeHazard? {
        val player = agent.body.player
        val candidates = buildList {
            if (threat != null) add(threat)
            for (other in agent.body.players()) {
                if (other !== player && other !== threat && other.isAlive && !other.isSpectator &&
                    senses.isOpponent(other)
                ) {
                    add(other)
                }
            }
        }
        val diver = candidates.firstOrNull { isDivingThreat(player, it) } ?: return null
        return CombatDecision.EvadeHazard(
            hazard = HazardKind.MACE_DROP,
            origin = diver.position(),
            raiseShield = hasReadyShield(player),
            elevate = false,
        )
    }

    private fun isDivingThreat(self: Player, enemy: Player): Boolean {
        if (enemy.onGround()) return false
        val heightGap = enemy.y - self.y
        if (heightGap < MACE_HEIGHT_ADVANTAGE) return false
        val dx = enemy.x - self.x
        val dz = enemy.z - self.z
        if (dx * dx + dz * dz > MACE_HORIZONTAL_RANGE * MACE_HORIZONTAL_RANGE) return false
        return enemy.deltaMovement.y <= MACE_FALL_VELOCITY ||
            enemy.fallDistance >= MACE_HEIGHT_ADVANTAGE ||
            enemy.mainHandItem.`is`(Items.MACE)
    }

    private fun escapeDirection(playerPos: Vec3, hazard: CombatDecision.EvadeHazard): Vec3 {
        val raw = playerPos.subtract(hazard.origin).multiply(1.0, 0.0, 1.0)
        if (raw.lengthSqr() < 1.0E-4) return Vec3(1.0, 0.0, 0.0)
        val away = raw.normalize()
        if (hazard.hazard == HazardKind.MACE_DROP) {
            val side = Vec3(-away.z, 0.0, away.x)
            return away.add(side).normalize()
        }
        return away
    }

    private fun elevatedEscapeTarget(agent: Agent, hazardOrigin: Vec3, escapeDir: Vec3): Vec3 {
        val player = agent.body.player
        val level = agent.body.level
        val feet = player.blockPosition()
        var best: BlockPos? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (dx in -3..3) {
            for (dz in -3..3) {
                for (dy in 1..2) {
                    val cell = feet.offset(dx, dy, dz)
                    if (!canStandAt(level, cell)) continue
                    val dist = Vec3.atBottomCenterOf(cell).distanceTo(hazardOrigin)
                    val score = dist + dy * 2.5
                    if (score > bestScore) {
                        best = cell
                        bestScore = score
                    }
                }
            }
        }
        return best?.let(Vec3::atBottomCenterOf) ?: player.position().add(escapeDir.scale(EVADE_DISTANCE))
    }

    private fun canStandAt(level: Level, pos: BlockPos): Boolean {
        val below = pos.below()
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP) &&
            level.getBlockState(pos).getCollisionShape(level, pos).isEmpty &&
            level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty
    }

    private fun tryRaiseShield(agent: Agent, threatOrigin: Vec3) {
        val player = agent.body.player
        if (!hasReadyShield(player)) return
        val look = rotationToward(player.eyePosition, threatOrigin)
        agent.body.look(look, LookPurpose.AIM)
        val inventory = player.inventory
        if (inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.SHIELD)) {
            agent.body.startUsingItem(InteractionHand.OFF_HAND)
            return
        }
        val slot = inventory.slotOf(ItemMatch.of(Items.SHIELD))
        if (slot >= 0) {
            agent.body.hold(slot)
            agent.body.startUsingItem(InteractionHand.MAIN_HAND)
        }
    }

    private fun hasReadyShield(player: Player): Boolean {
        if (player.cooldowns.isOnCooldown(Items.SHIELD)) return false
        val inv = player.inventory
        return inv.getItem(Inventory.SLOT_OFFHAND).`is`(Items.SHIELD) || inv.countItem(Items.SHIELD) > 0
    }

    private fun rotationToward(from: Vec3, to: Vec3): ViewRotation {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val horiz = sqrt(dx * dx + dz * dz).coerceAtLeast(1.0E-6)
        val yRot = Math.toDegrees(atan2(-dx, dz)).toFloat()
        val xRot = Math.toDegrees(-atan2(dy, horiz)).toFloat()
        return ViewRotation(yRot, xRot)
    }

    private fun findNearbyBlock(
        center: BlockPos,
        radius: Int,
        yMin: Int,
        yMax: Int,
        predicate: (BlockPos) -> Boolean,
    ): BlockPos? {
        var best: BlockPos? = null
        var bestDist = Double.POSITIVE_INFINITY
        for (dy in yMin..yMax) {
            for (dx in -radius..radius) {
                for (dz in -radius..radius) {
                    val pos = center.offset(dx, dy, dz)
                    val dist = pos.distSqr(center)
                    if (dist < bestDist && predicate(pos)) {
                        best = pos
                        bestDist = dist
                    }
                }
            }
        }
        return best
    }
}
