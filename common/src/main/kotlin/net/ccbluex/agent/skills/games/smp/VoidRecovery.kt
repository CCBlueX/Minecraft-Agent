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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Items
import kotlin.math.sqrt

/**
 * End void-edge detection and active void-fall recovery pairing [net.ccbluex.agent.skills.voidrescue.VoidRescue] with
 * elytra + firework rocket recovery, ender-pearl throwbacks and chorus blinks.
 *
 * @agent gemini-4-neon
 */
internal object VoidRecovery {

    private const val CLIMB_PITCH = -30f
    private const val PEARL_ARC_PITCH = -24f

    fun isOverVoid(level: Level, pos: BlockPos): Boolean {
        val minY = level.minY
        var y = pos.y - 1
        while (y >= minY) {
            val cell = BlockPos(pos.x, y, pos.z)
            if (!level.getBlockState(cell).getCollisionShape(level, cell).isEmpty) return false
            y--
        }
        return true
    }

    fun isNearVoidEdge(level: Level, feet: BlockPos, radius: Int): Boolean {
        val r = radius.coerceIn(1, 4)
        for (dx in -r..r) {
            for (dz in -r..r) {
                if (dx == 0 && dz == 0) continue
                if (isOverVoid(level, feet.offset(dx, 0, dz))) return true
            }
        }
        return false
    }

    fun recoveryStep(agent: Agent, senses: Senses, safeGround: Vec3?): VoidRecoveryAction {
        val player = agent.body.player
        val level = agent.body.level
        val feet = player.blockPosition()
        if (player.onGround()) {
            val hold = level.dimension() == Level.END && isNearVoidEdge(level, feet, radius = 1)
            if (hold) agent.body.safeWalk = true
            return if (hold) VoidRecoveryAction.EDGE_HOLD else VoidRecoveryAction.NONE
        }
        if (!isOverVoid(level, feet)) return VoidRecoveryAction.NONE
        val target = safeGround ?: senses.ownSpawn
        val action = when {
            tryElytraRocketClimb(agent, target) -> VoidRecoveryAction.ELYTRA_ROCKET_CLIMB
            tryPearlBack(agent, target) -> VoidRecoveryAction.PEARL_BACK
            tryChorusBlink(agent) -> VoidRecoveryAction.CHORUS_BLINK
            else -> {
                agent.skills.voidRescue?.tick(agent)
                VoidRecoveryAction.CLUTCH_BLOCK
            }
        }
        agent.customVoidRecovery = true
        return action
    }

    private fun tryElytraRocketClimb(agent: Agent, target: Vec3?): Boolean {
        val player = agent.body.player
        val rocketSlot = player.inventory.slotOf(ItemMatch.of(Items.FIREWORK_ROCKET))
        if (rocketSlot < 0) return false
        if (!player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)) {
            if (!ArmorMaintenance.swapChestTo(agent, ChestMode.ELYTRA)) return false
        }
        val yaw = target?.let { ViewRotation.fromVector(it.subtract(player.position())).yRot } ?: player.yRot
        agent.body.look(ViewRotation(yaw, CLIMB_PITCH), LookPurpose.STEER)
        if (!player.isFallFlying) {
            agent.press(
                Input(
                    forward = true,
                    backward = false,
                    left = false,
                    right = false,
                    jump = true,
                    shift = false,
                    sprint = false,
                ),
                exact = true,
            )
            return true
        }
        val hotbar = agent.body.hold(rocketSlot)
        agent.body.selectHotbarSlot(hotbar)
        agent.body.useItem(InteractionHand.MAIN_HAND)
        agent.press(
            Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = false,
                shift = false,
                sprint = true,
            ),
            exact = true,
        )
        return true
    }

    private fun tryPearlBack(agent: Agent, target: Vec3?): Boolean {
        if (target == null) return false
        val player = agent.body.player
        if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL)) return false
        val pearlSlot = player.inventory.slotOf(ItemMatch.of(Items.ENDER_PEARL))
        if (pearlSlot < 0) return false
        val aim = Throws.pearlToGround(agent.body.level, player, target, agent.body.players())
            ?: ViewRotation(ViewRotation.fromVector(target.subtract(player.position())).yRot, PEARL_ARC_PITCH)
        val hotbar = agent.body.hold(pearlSlot)
        agent.body.selectHotbarSlot(hotbar)
        agent.body.look(aim, LookPurpose.STEER)
        agent.takeMovement()
        return agent.body.useItem(InteractionHand.MAIN_HAND)
    }

    private fun tryChorusBlink(agent: Agent): Boolean {
        val player = agent.body.player
        if (player.cooldowns.isOnCooldown(Items.CHORUS_FRUIT)) return false
        val slot = player.inventory.slotOf(ItemMatch.of(Items.CHORUS_FRUIT))
        if (slot < 0) return false
        val hotbar = agent.body.hold(slot)
        agent.body.selectHotbarSlot(hotbar)
        agent.takeMovement()
        if (!agent.body.isUsingItem) agent.body.startUsingItem(InteractionHand.MAIN_HAND)
        return true
    }

    fun applyPortalEscapeAction(
        agent: Agent,
        senses: Senses,
        trap: PortalTrap,
        action: PortalEscapeAction,
    ) {
        when (action) {
            PortalEscapeAction.PRE_BUFF_FIRE_RESISTANCE -> {
                val fireRes = CombatBuffs.findFireResistanceSlot(agent.body.player) ?: return
                CombatBuffs.applyBuffStep(agent, fireRes.first, fireRes.second)
            }
            PortalEscapeAction.WATER_CLEAR -> {
                val kind = if (PortalHazardKind.LAVA_TRAP in trap.hazards) TrapKind.LAVA else TrapKind.COBWEB
                TrapEscape.escapeStep(agent, senses, TrapSituation(kind, agent.body.player.blockPosition()))
            }
            PortalEscapeAction.CHORUS_ESCAPE -> {
                val target = trap.breakTarget ?: agent.body.player.blockPosition().north()
                TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.BOXED_IN, target))
            }
            PortalEscapeAction.BREAK_CAGE -> {
                if (PortalHazardKind.COBWEB_TRAP in trap.hazards) {
                    val web = DimensionLoops.findCobwebPos(agent.body.level, agent.body.player.blockPosition())
                        ?: agent.body.player.blockPosition()
                    TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.COBWEB, web))
                } else {
                    val target = trap.breakTarget ?: return
                    TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.BOXED_IN, target))
                }
            }
            PortalEscapeAction.EVADE_AMBUSH -> applyAmbushEvasion(agent, senses, trap)
            PortalEscapeAction.EQUIP_TOTEM,
            PortalEscapeAction.EMERGENCY_TELEPORT,
            PortalEscapeAction.NONE,
            -> Unit
        }
    }

    private fun applyAmbushEvasion(agent: Agent, senses: Senses, trap: PortalTrap) {
        if (PortalHazardKind.CRYSTAL_AMBUSH in trap.hazards) {
            PvpHazards.detect(agent, senses, trap.camper)?.let {
                Combat.evadeStep(agent, it)
                return
            }
        }
        val camper = trap.camper
        if (camper != null) {
            val player = agent.body.player
            val canPearl = player.inventory.countItem(Items.ENDER_PEARL) > 0 &&
                !player.cooldowns.isOnCooldown(Items.ENDER_PEARL)
            Combat.fleeStep(agent, camper, usePearl = canPearl, useElytra = CombatCounterplay.canElytraEscape(agent))
            return
        }
        if (PortalHazardKind.LAVA_TRAP in trap.hazards) {
            val feet = agent.body.player.blockPosition()
            val level = agent.body.level
            val standingInLava = level.getFluidState(feet).type == Fluid.LAVA ||
                level.getBlockState(feet).`is`(Blocks.LAVA)
            if (standingInLava) {
                TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.LAVA, feet))
            } else {
                stepAwayFromPortal(agent, trap.portalPos)
            }
        }
    }

    private fun stepAwayFromPortal(agent: Agent, portalPos: BlockPos) {
        val pos = agent.body.player.position()
        val dx = pos.x - (portalPos.x + 0.5)
        val dz = pos.z - (portalPos.z + 0.5)
        val len = sqrt(dx * dx + dz * dz)
        val dirX = if (len > 0.1) dx / len else 1.0
        val dirZ = if (len > 0.1) dz / len else 0.0
        val away = Vec3(pos.x + dirX * 6.0, pos.y, pos.z + dirZ * 6.0)
        agent.walkTo(away, 1.0)
        agent.body.press(
            Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = false,
                shift = false,
                sprint = true,
            ),
            exact = false,
        )
    }
}
