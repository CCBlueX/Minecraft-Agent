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
import net.ccbluex.agent.math.awayFrom
import net.ccbluex.agent.math.rotationTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.isPassable
import net.ccbluex.agent.world.item.Items

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal enum class VoidRecovery {
    ELYTRA_ROCKET_CLIMB,
    PEARL_BACK,
    CHORUS_BLINK,
    CLUTCH_BLOCK,
}

/**
 * Gets the bot away with pearls, rockets and chorus fruit: from an opponent, or back out of the void.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Flight(private val session: Session) {
    private val agent = session.agent
    private val body get() = agent.body
    private val player get() = body.player
    private var nextRocketAt = 0L
    private var isJumping = false

    fun canPearlFrom(threat: Player): Boolean =
        player.usableSlot(Items.ENDER_PEARL) >= 0 && player.distanceTo(threat) <= 10.0

    fun canGlide(): Boolean {
        val carried = player.inventory.stacks + player.getItemBySlot(EquipmentSlot.CHEST)
        return carried.any(ChestMode.ELYTRA::matches) && player.inventory.countItem(Items.FIREWORK_ROCKET) > 0 &&
            body.level.isPassable(player.blockPosition().above(2))
    }

    /**
     * One tick of getting away from [threat]; true when a pearl or a rocket went off.
     */
    fun flee(threat: Player, usesPearl: Boolean = true, usesElytra: Boolean = true): Boolean {
        agent.skills.fight?.disengage()
        session.equipTotem()
        if (usesPearl && pearlAwayFrom(threat)) return true
        if (usesElytra && canGlide()) return glideAwayFrom(threat)
        stepAwayFrom(threat.position(), distance = 12.0)
        return false
    }

    fun stepAwayFrom(danger: Vec3, distance: Double) {
        val from = player.position()
        agent.walkTo(from.add(from.awayFrom(danger).scale(distance)), 1.0)
    }

    private fun pearlAwayFrom(threat: Player): Boolean {
        val slot = player.usableSlot(Items.ENDER_PEARL)
        if (slot < 0) return false
        val danger = threat.position()
        val rotation = Throws.pearlAway(
            world = body.level,
            player = player,
            from = danger,
            min = 12.0,
            entities = body.players(),
        ) ?: ViewRotation(yRotAwayFrom(danger), -28f)
        body.hold(slot)
        body.look(rotation, LookPurpose.AIM)
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
        body.releaseHotbarSlot()
        return true
    }

    private fun yRotAwayFrom(danger: Vec3): Float =
        ViewRotation.fromVector(player.position().awayFrom(danger)).yRot

    /**
     * Takes off with an elytra, which needs the jump key pressed anew in the air, and climbs away on rockets.
     */
    private fun glideAwayFrom(threat: Player): Boolean {
        session.swapChestTo(ChestMode.ELYTRA)
        val xRot = when {
            !player.isFallFlying -> -28f
            player.y < threat.y + 8.0 -> -22f
            else -> -6f
        }
        body.look(ViewRotation(yRotAwayFrom(threat.position()), xRot), LookPurpose.STEER)
        if (!takeOff()) return false
        return fireRocket()
    }

    private fun takeOff(): Boolean {
        isJumping = !player.isFallFlying && (player.onGround() || !isJumping)
        agent.press(runForward(jump = isJumping), exact = true)
        return player.isFallFlying
    }

    /** @agent gemini-4-neon */
    private fun fireRocket(): Boolean {
        if (session.ticks < nextRocketAt) return false
        val isInOffhand = player.offhandItem.`is`(Items.FIREWORK_ROCKET)
        if (!isInOffhand) {
            val slot = player.usableSlot(Items.FIREWORK_ROCKET)
            if (slot < 0) return false
            body.hold(slot)
        }
        val hand = if (isInOffhand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val isFired = body.useItem(hand)
        if (isFired) {
            body.swing(hand)
            nextRocketAt = session.ticks + 18
        }
        if (!isInOffhand) body.releaseHotbarSlot()
        return isFired
    }

    /**
     * One tick of a fall into the void: back to [safeGround] with the best the bot carries.
     */
    fun leaveVoid(safeGround: Vec3?): VoidRecovery {
        val target = safeGround ?: session.senses.ownSpawn
        val recovery = when {
            climbTowards(target) -> VoidRecovery.ELYTRA_ROCKET_CLIMB
            target != null && pearlTo(target) -> VoidRecovery.PEARL_BACK
            eatChorus() -> VoidRecovery.CHORUS_BLINK
            else -> VoidRecovery.CLUTCH_BLOCK
        }
        if (recovery == VoidRecovery.CLUTCH_BLOCK) agent.skills.voidRescue?.tick(agent)
        agent.customVoidRecovery = true
        return recovery
    }

    private fun climbTowards(target: Vec3?): Boolean {
        if (player.inventory.countItem(Items.FIREWORK_ROCKET) == 0) return false
        val wearsElytra = player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
        if (!wearsElytra && !session.swapChestTo(ChestMode.ELYTRA)) return false
        val yRot = target?.let { player.position().rotationTo(it).yRot } ?: player.yRot
        body.look(ViewRotation(yRot, -30f), LookPurpose.STEER)
        if (takeOff()) fireRocket()
        return true
    }

    /**
     * One tick of gliding down around [ground]; false when the bot does not fly.
     */
    fun glideTo(ground: Vec3): Boolean {
        if (!player.isFallFlying) return false
        body.look(ViewRotation(player.position().rotationTo(ground).yRot, 15f), LookPurpose.STEER)
        agent.press(runForward(), exact = true)
        return true
    }

    private fun pearlTo(target: Vec3): Boolean {
        val slot = player.usableSlot(Items.ENDER_PEARL)
        if (slot < 0) return false
        val aim = Throws.pearlToGround(body.level, player, target, body.players())
            ?: ViewRotation(player.position().rotationTo(target).yRot, -24f)
        body.hold(slot)
        body.look(aim, LookPurpose.STEER)
        agent.takeMovement()
        return body.useItem(InteractionHand.MAIN_HAND)
    }

    private fun eatChorus(): Boolean {
        val slot = player.usableSlot(Items.CHORUS_FRUIT)
        if (slot < 0) return false
        body.hold(slot)
        agent.takeMovement()
        if (!body.isUsingItem) body.startUsingItem(InteractionHand.MAIN_HAND)
        return true
    }
}
