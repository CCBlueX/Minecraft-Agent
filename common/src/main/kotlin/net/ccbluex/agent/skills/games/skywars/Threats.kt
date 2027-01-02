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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.skills.CARRIED_SLOTS
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.count
import net.ccbluex.agent.skills.fight.OutnumberedPlan
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * Whom a [Round] fights at once, whatever it was doing: whoever hit it lately or comes close, as long as it can walk
 * there; whoever is on a teammate; someone out on a bridge within a shot, or across a gap for an agent that likes
 * shooting. A shootout across the void nobody wins is paused, and a fight in which neither side takes damage is
 * left for a while. While it backs off to heal, only an enemy that caught up with it counts.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Threats(private val round: Round) {

    private val stalled = HashMap<Int, Long>()
    private var shootingSince = -1L
    private var shootingPausedUntil = 0L
    private var fightTarget: Player? = null
    private var fightSince = 0L
    private var ownHealth = 0f
    private var theirHealth = 0f

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun pick(): Player? {
        val now = round.ticks
        var enemy = if (round.plan?.activity == Activity.RETREAT) cornering() else select(now)
        val fight = round.agent.skills.fight
        if (enemy == null && fight?.isBusy == true) {
            enemy = (fight.target as? Player)?.takeIf {
                it.isAlive && !it.isRemoved && !it.isSpectator && round.senses.isOpponent(it)
            }
        }

        val player = round.player
        if (enemy != null && enemy.position().horizontalDistanceTo(player.position()) > MELEE) {
            if (shootingSince < 0) shootingSince = now
            if (now - shootingSince > SHOOTING_TICKS && fight?.isBusy != true) {
                shootingPausedUntil = now + SHOOTING_TICKS
                shootingSince = -1
                enemy = null
            }
        } else {
            shootingSince = -1
        }
        if (enemy != null && isStale(enemy, now)) {
            stalled[enemy.id] = now + Round.AVOID_TICKS
            enemy = null
        }
        if (enemy == null) fightTarget = null
        return enemy
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun cornering(): Player? {
        val player = round.player
        val reach = round.agent.body.maxAttackReach
        return round.enemies()
            .filter { abs(it.y - player.y) < CLOSE_HEIGHT }
            .map { it to it.position().horizontalDistanceTo(player.position()) }
            .filter { (enemy, distance) -> corners(distance, fighting = enemy === fightTarget, reach = reach) }
            .minByOrNull { it.second }
            ?.first
    }

    fun forgetStalled() {
        stalled.values.removeIf { it <= round.ticks }
    }

    fun isStalled(enemy: Player): Boolean = (stalled[enemy.id] ?: 0L) > round.ticks

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun select(now: Long): Player? {
        val player = round.player
        val canShoot = canShoot(player)
        val focus = (round.outnumbered.plan as? OutnumberedPlan.Focus)?.target
        round.targets.lastAttacker(ATTACKER_TICKS)?.let { attacker ->
            if (isValidAttacker(attacker, player, canShoot)) return attacker
        }
        if (focus != null && focus.isAlive && focus.distanceTo(player) <= FOCUS_RANGE) return focus

        val teammates = round.teammates()
        val lootingUnequipped = isLootingUnequipped(player)
        return round.enemies()
            .filter { !isStalled(it) && round.outnumbered.allows(it) }
            .map { it to it.position().horizontalDistanceTo(player.position()) }
            .filter { (enemy, distance) ->
                val meleeRange = if (enemy === fightTarget) MELEE + MELEE_HYSTERESIS else MELEE
                val close = distance <= meleeRange && abs(enemy.y - player.y) < CLOSE_HEIGHT && isReachable(enemy)
                val helping = distance < HELP_RANGE && teammates.any { it.distanceTo(enemy) < HELP_NEAR } &&
                    isReachable(enemy)
                val shot = !close && canShoot && canTakeShot(enemy, distance, now, lootingUnequipped)
                close || helping || shot
            }
            .minByOrNull { it.second }
            ?.first
    }

    private fun isLootingUnequipped(player: Player): Boolean {
        val looting = round.plan?.activity == Activity.LOOT || round.agent.skills.loot?.isLooting == true
        val unequipped = GearScore.bestWeapon(player.inventory) <= 0.0 || GearScore.wornArmor(player) <= 0.0
        return looting && unequipped && round.onIsland(player.position())
    }

    private fun canTakeShot(enemy: Player, distance: Double, now: Long, lootingUnequipped: Boolean): Boolean {
        if (now < shootingPausedUntil || distance <= MELEE || distance > RANGED) return false
        if (lootingUnequipped && (!round.approaches.isApproaching(enemy.id) || distance > LOOT_SHOT_RANGE)) {
            return false
        }
        if (!round.player.hasLineOfSight(enemy)) return false
        val ranged = round.agent.personality.ranged
        return if (!round.onIsland(enemy.position())) {
            distance <= 12 + 16 * ranged
        } else {
            ranged > 0.6 && distance < RANGED_ISLAND
        }
    }

    private fun isValidAttacker(attacker: Player, player: Player, canShoot: Boolean): Boolean {
        if (!attacker.isAlive || !round.senses.isOpponent(attacker) || !round.outnumbered.allows(attacker)) {
            return false
        }
        val inMelee = attacker.position().horizontalDistanceTo(player.position()) <= MELEE &&
            abs(attacker.y - player.y) < CLOSE_HEIGHT
        if (inMelee) return true
        return attacker.distanceToSqr(player) < ATTACKER_RANGE_SQR && (canShoot || isReachable(attacker))
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun isReachable(enemy: Player): Boolean {
        val player = round.player
        val reach = round.agent.body.maxAttackReach
        if (player.position().horizontalDistanceTo(enemy.position()) <= reach + HITBOX_SLACK &&
            abs(enemy.y - player.y) < CLOSE_HEIGHT
        ) {
            return true
        }
        return WayCost.of(round.terrain, player.position(), enemy.position()).bridgeBlocks == 0
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun isStale(enemy: Player, now: Long): Boolean {
        val own = round.player.health + round.player.absorptionAmount
        val theirs = enemy.health + enemy.absorptionAmount
        val activeMelee = isActiveMeleeTrader(enemy)
        val hurt = own < ownHealth - HEALTH_CHANGE || theirs < theirHealth - HEALTH_CHANGE
        if (enemy !== fightTarget || hurt || activeMelee) {
            fightTarget = enemy
            fightSince = now
        }
        ownHealth = own
        theirHealth = theirs
        return now - fightSince > STALE_TICKS
    }

    private fun isActiveMeleeTrader(enemy: Player): Boolean {
        val player = round.player
        if (enemy.position().horizontalDistanceTo(player.position()) > MELEE) return false
        if (abs(enemy.y - player.y) >= CLOSE_HEIGHT || !player.hasLineOfSight(enemy)) return false
        return enemy === round.targets.lastAttacker(STALE_TICKS) ||
            player.hurtTime > 0 ||
            enemy.hurtTime > 0 ||
            player.distanceTo(enemy) <= round.agent.body.maxAttackReach + HITBOX_SLACK
    }

    companion object {
        const val MELEE = 5.0
        const val MELEE_HYSTERESIS = 0.5
        const val HITBOX_SLACK = 0.5

        /**
         * Vanilla attack reach: an enemy this close hits it whether it runs or not.
         */
        const val REACH = 3.0
        const val CLOSE_HEIGHT = 3.0
        const val RANGED = 28.0
        const val RANGED_ISLAND = 18.0
        const val LOOT_SHOT_RANGE = 10.0
        const val HELP_RANGE = 18.0
        const val HELP_NEAR = 6.0
        const val FOCUS_RANGE = 8.0
        const val ATTACKER_TICKS = 100
        const val ATTACKER_RANGE_SQR = 64.0
        const val SHOOTING_TICKS = 200
        const val STALE_TICKS = 200
        const val HEALTH_CHANGE = 0.1f

        private val PROJECTILES = ItemMatch.of(
            Items.SNOWBALL,
            Items.EGG,
            Items.BLUE_EGG,
            Items.BROWN_EGG,
            Items.WIND_CHARGE,
        )

        /**
         * Whether an enemy [distance] away corners it while it backs off; one it is [fighting] holds it in melee.
         */
        fun corners(distance: Double, fighting: Boolean, reach: Double = REACH): Boolean =
            distance <= if (fighting) MELEE else reach

        /**
         * @agent claude-opus-5-5
         * @agent gemini-4-neon
         */
        fun canShoot(player: Player): Boolean {
            val inventory = player.inventory
            if (inventory.count(PROJECTILES) > 0) return true
            val hasInfinity = CARRIED_SLOTS.any { slot ->
                val stack = inventory.getItem(slot)
                stack.`is`(Items.BOW) && stack.getEnchantmentLevel(Enchantments.INFINITY) > 0
            }
            if (hasInfinity) return true
            return inventory.count(ItemMatch.of(Items.BOW)) > 0 && inventory.count(ItemMatch.of(Items.ARROW)) > 0
        }
    }
}
