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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.WeakHashMap
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Active modern PvP counterplay helpers for [Combat]: axe shield-disable with sword/mace follow-up swap, plus
 * elytra and firework-rocket burst disengagement while holding out combat tags.
 *
 * @agent gemini-4-neon
 */
internal object CombatCounterplay {

    private const val ROCKET_COOLDOWN_TICKS = 18L
    private const val REACH_BUFFER = 0.5
    private const val CHASE_RADIUS = 2.0
    private val lastRocketTick = WeakHashMap<Agent, Long>()
    private val lastJumpHeld = WeakHashMap<Agent, Boolean>()

    fun isShieldBlocking(target: Player): Boolean =
        target.isBlocking || (target.isUsingItem && target.useItem.`is`(Items.SHIELD))

    fun bestAxeSlot(inventory: Inventory): Int = (0 until Inventory.INVENTORY_SIZE)
        .filter { inventory.getItem(it).`is`(ItemTags.AXES) }
        .maxByOrNull { GearScore.weaponScore(inventory.getItem(it)) }
        ?: -1

    fun bestFollowUpWeaponSlot(inventory: Inventory): Int = (0 until Inventory.INVENTORY_SIZE)
        .filter { slot ->
            val stack = inventory.getItem(slot)
            stack.`is`(Items.MACE) || stack.`is`(ItemTags.SWORDS)
        }
        .maxByOrNull { slot ->
            val stack = inventory.getItem(slot)
            val bonus = if (stack.`is`(Items.MACE)) 1.0 else 0.0
            GearScore.weaponScore(stack) + bonus
        }
        ?: -1

    fun canElytraEscape(agent: Agent): Boolean {
        val player = agent.body.player
        if (!ArmorMaintenance.hasUsableElytra(player)) return false
        val hasRocket = player.offhandItem.`is`(Items.FIREWORK_ROCKET) ||
            player.inventory.countItem(Items.FIREWORK_ROCKET) > 0
        if (!hasRocket) return false
        val level = agent.body.level
        val headClear = player.blockPosition().above(2)
        return level.getBlockState(headClear).getCollisionShape(level, headClear).isEmpty
    }

    /**
     * Swaps to [decision.axeSlot] and strikes the blocking [decision.target] once in reach; returns true when an axe
     * strike landed and swaps immediately to [decision.followUpSlot] when the shield drops.
     */
    fun breakShieldStep(agent: Agent, decision: CombatDecision.BreakShield): Boolean {
        agent.skills.fight?.disengage()
        Combat.ensureOffhandTotem(agent)
        val player = agent.body.player
        val target = decision.target
        val hotbar = agent.body.hold(decision.axeSlot)
        agent.body.selectHotbarSlot(hotbar)
        val aimPoint = target.position().add(0.0, target.eyeHeight * 0.65, 0.0)
        agent.body.look(rotationToward(player.eyePosition, aimPoint), LookPurpose.STEER)
        val reach = maxOf(agent.body.maxAttackReach, 3.0) + REACH_BUFFER
        if (player.distanceTo(target) > reach) {
            agent.walkTo(target.position(), CHASE_RADIUS)
            return false
        }
        agent.body.attack(target)
        agent.body.swing(InteractionHand.MAIN_HAND)
        if (!isShieldBlocking(target) && decision.followUpSlot >= 0) {
            val followHotbar = agent.body.hold(decision.followUpSlot)
            agent.body.selectHotbarSlot(followHotbar)
        }
        return true
    }

    /**
     * Equips [followUpSlot] (sword or mace) after a shield disable and lands an immediate follow-up strike if in reach.
     */
    fun followUpStrikeStep(agent: Agent, target: Player, followUpSlot: Int): Boolean {
        if (followUpSlot < 0) return false
        val player = agent.body.player
        val hotbar = agent.body.hold(followUpSlot)
        agent.body.selectHotbarSlot(hotbar)
        val aimPoint = target.position().add(0.0, target.eyeHeight * 0.65, 0.0)
        agent.body.look(rotationToward(player.eyePosition, aimPoint), LookPurpose.STEER)
        val reach = maxOf(agent.body.maxAttackReach, 3.0) + REACH_BUFFER
        if (player.distanceTo(target) > reach) return false
        agent.body.attack(target)
        agent.body.swing(InteractionHand.MAIN_HAND)
        return true
    }

    /**
     * Launches into an elytra glide away from [threat] and fires a firework rocket boost once airborne; returns true
     * on ticks when a rocket boost is triggered.
     */
    fun elytraDisengageStep(agent: Agent, threat: Player): Boolean {
        ArmorMaintenance.swapChestTo(agent, ChestMode.ELYTRA)
        val player = agent.body.player
        val away = awayDirection(player.position(), threat.position())
        val yRot = Math.toDegrees(atan2(-away.x, away.z)).toFloat()
        val xRot = when {
            !player.isFallFlying -> -28f
            player.y < threat.y + 8.0 -> -22f
            else -> -6f
        }
        agent.body.look(ViewRotation(yRot, xRot), LookPurpose.STEER)
        if (!player.isFallFlying) {
            val prevJump = lastJumpHeld[agent] ?: false
            val jump = player.onGround() || !prevJump
            lastJumpHeld[agent] = jump
            agent.body.press(
                Input(
                    forward = true,
                    backward = false,
                    left = false,
                    right = false,
                    jump = jump,
                    shift = false,
                    sprint = true,
                ),
                exact = true,
            )
            return false
        }
        lastJumpHeld[agent] = false
        return tryFireRocket(agent)
    }

    private fun tryFireRocket(agent: Agent): Boolean {
        val player = agent.body.player
        val now = player.tickCount.toLong()
        val prev = lastRocketTick[agent] ?: -ROCKET_COOLDOWN_TICKS
        if (now - prev < ROCKET_COOLDOWN_TICKS) return false
        val offhandRocket = player.offhandItem.`is`(Items.FIREWORK_ROCKET)
        val hand = if (offhandRocket) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        if (!offhandRocket) {
            val slot = player.inventory.slotOf(ItemMatch.of(Items.FIREWORK_ROCKET))
            if (slot < 0) return false
            val hotbar = agent.body.hold(slot)
            agent.body.selectHotbarSlot(hotbar)
        }
        val fired = agent.body.useItem(hand)
        if (fired) {
            agent.body.swing(hand)
            lastRocketTick[agent] = now
        }
        if (!offhandRocket) agent.body.releaseHotbarSlot()
        return fired
    }

    private fun awayDirection(from: Vec3, threat: Vec3): Vec3 {
        val delta = from.subtract(threat).multiply(1.0, 0.0, 1.0)
        return if (delta.lengthSqr() >= 1.0E-4) delta.normalize() else Vec3(1.0, 0.0, 0.0)
    }

    private fun rotationToward(from: Vec3, to: Vec3): ViewRotation {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val horiz = sqrt(dx * dx + dz * dz).coerceAtLeast(1.0E-6)
        return ViewRotation(
            Math.toDegrees(atan2(-dx, dz)).toFloat(),
            Math.toDegrees(-atan2(dy, horiz)).toFloat(),
        )
    }
}
