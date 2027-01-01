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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.picks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Blaze
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.item.Items

private const val BLAZE_KILL_LIMIT = 400
private const val SNOWBALL_RANGE = 18.0
private const val SNOWBALL_COOLDOWN = 6
private const val SHIELD_RANGE = 16.0
private const val FORTRESS_RANGE = 48
private const val ROOM_SIZE = 12.0

/**
 * Hunts blazes within [searchRadius] (or camps the nearest spawner when none are up) until carrying [targetRods] blaze
 * rods or [timeoutTicks] elapses. Raises a carried shield when a blaze charges fireballs, throws snowballs at hovering
 * blazes, finishes reachable blazes in melee, and collects dropped rods.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.huntBlazes(
    targetRods: Int = 7,
    searchRadius: Int = 32,
    timeoutTicks: Int = 1200,
): Boolean {
    val inventory = body.player.inventory
    val startTick = ticks
    while (body.player.isAlive && inventory.countItem(Items.BLAZE_ROD) < targetRods &&
        ticks - startTick < timeoutTicks
    ) {
        val blaze = nearestBlaze(searchRadius.toDouble())
        if (blaze != null) {
            if (fireResistancePotionSlot() != null) drinkFireResistance()
            fightBlaze(blaze)
            continue
        }
        val spawner = nearestSpawner(searchRadius)
        if (spawner != null) {
            goTo(Vec3.atBottomCenterOf(spawner), 5.0)
            waitTicks(15)
        } else if (!searchFortress()) {
            return false
        }
    }
    return inventory.countItem(Items.BLAZE_ROD) >= targetRods
}

/**
 * Walks to the nearest part of the fortress it has not been to; false when none is left in sight.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.searchFortress(): Boolean {
    val level = body.level
    val part = level.nearestBlocks(body.player.blockPosition(), FORTRESS_RANGE, STRUCTURE_DEPTH, 1) { pos, state ->
        state.`is`(Blocks.NETHER_BRICKS) && level.getBlockState(pos.above()).isAir &&
            level.getBlockState(pos.above(2)).isAir && walkedTo.none { it.closerThan(pos, ROOM_SIZE) }
    }.firstOrNull() ?: return false
    walkedTo += part
    listener.step("searching the fortress at ${part.toShortString()}")
    walkThroughNether(Vec3.atBottomCenterOf(part.above()), 2.0)
    return true
}

private suspend fun Agent.fightBlaze(blaze: Blaze): Boolean {
    skills.fight?.disengage()
    val rodsBefore = body.player.inventory.countItem(Items.BLAZE_ROD)
    val weapon = body.player.inventory.bestSlot(GearScore::weaponScore)
    var lastThrow = -SNOWBALL_COOLDOWN
    try {
        val weaponHotbar = if (weapon >= 0) hold(weapon) else -1
        tickUntil { elapsed ->
            val player = body.player
            if (!blaze.isAlive || !player.isAlive || elapsed >= BLAZE_KILL_LIMIT) return@tickUntil true
            lastThrow = tickBlazeCombat(blaze, weaponHotbar, elapsed, lastThrow)
            false
        }
    } finally {
        if (body.isUsingItem) body.releaseUsingItem()
        body.releaseHotbarSlot()
    }
    if (blaze.isAlive) return false
    val dropPos = blaze.position()
    tickConditional(10) {
        takeMovement()
        body.player.inventory.countItem(Items.BLAZE_ROD) > rodsBefore || hasBlazeRodDropNear(dropPos)
    }
    if (body.player.inventory.countItem(Items.BLAZE_ROD) <= rodsBefore) pickUpItems(dropPos)
    return true
}

private fun Agent.hasBlazeRodDropNear(center: Vec3): Boolean =
    body.level.getEntitiesOfClass(ItemEntity::class.java, body.player.boundingBox.inflate(8.0)) {
        it.isAlive && it.item.`is`(Items.BLAZE_ROD) && it.position().distanceTo(center) <= 4.0
    }.isNotEmpty()

private fun Agent.tickBlazeCombat(blaze: Blaze, weaponHotbar: Int, elapsed: Int, lastThrow: Int): Int {
    val player = body.player
    val dist = player.distanceTo(blaze).toDouble()
    val shooter = if (holdShield()) chargedBlaze(blaze) else null
    val faced = shooter ?: blaze
    body.look(ViewRotation.fromVector(faced.boundingBox.center.subtract(player.eyePosition)), LookPurpose.AIM)
    if (shooter != null) {
        takeMovement()
        if (!body.isUsingItem) body.startUsingItem(InteractionHand.OFF_HAND)
        return lastThrow
    }
    if (body.isUsingItem) body.releaseUsingItem()
    if (dist > body.maxAttackReach && dist <= SNOWBALL_RANGE && elapsed - lastThrow >= SNOWBALL_COOLDOWN &&
        player.hasLineOfSight(blaze)
    ) {
        val snowSlot = snowballHotbar()
        if (snowSlot >= 0) {
            body.selectHotbarSlot(snowSlot)
            body.useItem(InteractionHand.MAIN_HAND)
            return elapsed
        }
    }
    if (weaponHotbar >= 0) body.selectHotbarSlot(weaponHotbar)
    approachAndStrike(blaze, dist)
    return lastThrow
}

/**
 * The nearest blaze about to shoot at the player, unless [target] is close enough to hit first.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.chargedBlaze(target: Blaze): Blaze? {
    val player = body.player
    if (player.distanceTo(target) <= body.maxAttackReach) return null
    return body.level.getEntitiesOfClass(Blaze::class.java, player.boundingBox.inflate(SHIELD_RANGE)) {
        it.isAlive && it.isCharged && player.hasLineOfSight(it)
    }.minByOrNull { it.distanceTo(player) }
}

private fun Agent.approachAndStrike(blaze: Blaze, dist: Double) {
    val player = body.player
    if (dist <= body.maxAttackReach && player.hasLineOfSight(blaze)) {
        if (dist > 2.0) {
            val move = getDirectionalInputTowards(blaze.position().subtract(player.position()), body.inputYRot)
            press(move, exact = false)
        } else {
            takeMovement()
        }
        if (body.attackStrength >= 0.95f && body.picks(blaze, body.maxAttackReach) && navigator.canHit(blaze)) {
            body.attack(blaze)
        }
    } else {
        walkTo(blaze.position(), 2.0)
    }
}

private fun Agent.holdShield(): Boolean = body.player.offhandItem.`is`(Items.SHIELD)

private fun Agent.snowballHotbar(): Int =
    (0 until Inventory.SELECTION_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(Items.SNOWBALL) } ?: -1

private fun Agent.nearestBlaze(radius: Double): Blaze? {
    val player = body.player
    return body.level.getEntitiesOfClass(Blaze::class.java, player.boundingBox.inflate(radius)) {
        it.isAlive && !it.isDeadOrDying
    }.minByOrNull { it.distanceToSqr(player) }
}

private fun Agent.nearestSpawner(radius: Int): BlockPos? =
    body.level.nearestBlocks(body.player.blockPosition(), radius, 12, 1) { _, state ->
        state.`is`(Blocks.SPAWNER)
    }.firstOrNull()
