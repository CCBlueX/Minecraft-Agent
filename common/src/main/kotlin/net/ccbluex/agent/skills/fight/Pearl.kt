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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.isGoldenApple
import net.ccbluex.agent.world.item.Items

/**
 * Holds an ender pearl and throws it once the sent rotation lands it where it should.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal abstract class PearlThrow(priority: Int, cooldown: Int) : Technique(Skill.PEARL, priority, cooldown) {

    private var since = 0L

    override fun begin(fight: BuiltInFight) {
        fight.hands.hold { it.isOf(Items.ENDER_PEARL) }
        since = fight.tick
    }

    /**
     * Turns to [rotation] for up to ten ticks and throws as soon as [lands] says so; true while it still aims.
     */
    protected fun aimAndThrow(fight: BuiltInFight, rotation: ViewRotation, lands: () -> Boolean): Boolean {
        fight.lookAt(rotation, 3.0)
        if (!lands()) return fight.tick - since <= 10
        if (fight.hands.mainHand.isOf(Items.ENDER_PEARL)) fight.hands.use()
        return false
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()
}

/**
 * Far away: a pearl onto the target, thrown once the sent rotation brings the fighter down on the target's ground.
 *
 * @agent claude-opus-5-5
 */
internal class Pearl : PearlThrow(20, 200) {

    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        return fight.horizontalDistance() in MIN_RANGE..MAX_RANGE && fight.player.onGround() &&
            fight.hands.has { it.isOf(Items.ENDER_PEARL) } &&
            !fight.player.cooldowns.isOnCooldown(Items.ENDER_PEARL) &&
            fight.hasLineOfSight(target)
    }

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        val level = fight.body.level
        val players = fight.body.players()
        val rotation = Throws.pearlRotation(level, fight.player, target.position(), players) ?: return false
        return aimAndThrow(fight, rotation) {
            Throws.pearlLandsAt(level, fight.player, fight.body.sentRotation, target.position(), players)
        }
    }

    private companion object {
        const val MIN_RANGE = 14.0
        const val MAX_RANGE = 45.0
    }
}

/**
 * Low with a golden apple to eat and the target close: a pearl onto ground away from it, so the apple goes down out of
 * reach; the fight picks the target up again after.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class EscapePearl : PearlThrow(85, 200) {

    private var rotation: ViewRotation? = null
    private var searchAt = 0L

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val player = fight.player
        if (player.health + player.absorptionAmount <= MIN_HP) return false
        val pearl = fight.hands.has { it.isOf(Items.ENDER_PEARL) }
        if (!wants(fight.health(), fight.distance(), pearl, fight.hands.has { it.isGoldenApple })) return false
        if (!player.onGround() || player.cooldowns.isOnCooldown(Items.ENDER_PEARL)) return false
        if (fight.tick < searchAt) return false
        rotation = Throws.pearlAway(fight.body.level, player, target.position(), MIN_AWAY, fight.body.players())
        if (rotation == null) searchAt = fight.tick + 20
        return rotation != null
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        fight.moveControlled = true
        val rotation = rotation ?: return false
        return aimAndThrow(fight, rotation) {
            fight.aimed(rotation, 3.0) &&
                Throws.pearlLands(fight.body.level, fight.player, fight.body.sentRotation, fight.body.players())
        }
    }

    companion object {
        const val MIN_HP = 6f
        const val LOW = 0.35
        const val CLOSE = 6.0
        const val MIN_AWAY = 10.0

        /**
         * Whether a fighter at [health] (share of max) with [distance] to its target escapes by pearl.
         */
        fun wants(health: Double, distance: Double, hasPearl: Boolean, hasApple: Boolean): Boolean =
            hasPearl && hasApple && health < LOW && distance <= CLOSE
    }
}
