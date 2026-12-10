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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.world.entity.Player

/**
 * What a think weighs, gathered from the round. A null field means that activity cannot be taken up now.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal data class Facts(
    val seconds: Int = 0,
    val bedAlive: Boolean = true,
    /**
     * 0 on the own island, else the distance to its spawn over 60, at most 1.
     */
    val away: Double = 0.0,
    val current: Activity? = null,
    /**
     * A rusher on its way with its kit.
     */
    val setOut: Boolean = false,

    /**
     * The layer of the next defence block, null when none can go down or its blocks are sold nowhere.
     */
    val coverLayer: Int? = null,
    val hasCoverBlocks: Boolean = false,
    val affordsCoverBlocks: Boolean = false,
    val coverers: Int = 0,
    val openSpots: Int = 0,

    /**
     * How far the intruder is from the base; null without one.
     */
    val intruderDistance: Double? = null,
    val defenders: Int = 0,
    val intruders: Int = 0,
    val nobodyHome: Boolean = false,
    /**
     * A rusher within a few blocks of the bed it goes for.
     */
    val almostThere: Boolean = false,

    /**
     * The next wish's urgency; null without a wish it can buy or gather for.
     */
    val wishUrgency: Double? = null,
    val wishIsWool: Boolean = false,
    val affordsWish: Boolean = false,

    /**
     * Whether a diamond trip is open: an upgrade to save for, a generator, no rest after the last trip.
     */
    val diamondTrip: Boolean = false,
    val diamondMates: Int = 0,
    val enoughDiamonds: Boolean = false,
    val hasSword: Boolean = true,

    val emeraldTrip: Boolean = false,
    val emeraldMates: Int = 0,
    val emeralds: Int = 0,
    val hasIronSword: Boolean = false,
    val hasChainArmor: Boolean = false,

    /**
     * Whether the upgrade it can buy is the one it saves for; null when it can buy none.
     */
    val upgradeIsWanted: Boolean? = null,

    val hasRushTarget: Boolean = false,
    val rushTargetAvoided: Boolean = false,
    /**
     * The bed rushed for is seen with no hard block against it or nobody of its team by it.
     */
    val rushTargetIsWeak: Boolean = false,
    val wool: Int = 0,

    val hasPrey: Boolean = false,
    val hunters: Int = 0,

    /**
     * How far the enemy of a teammate in a fight is; null without such a fight.
     */
    val brawlDistance: Double? = null,
    val brawlMateIsReal: Boolean = false,

    val strategy: Strategy = Strategy.ADAPTIVE,
)

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.hasBlocks(): Boolean {
    val blocks = agent.navigator.options.placeableBlocks
    val inventory = self.inventory
    return (0 until inventory.containerSize).any { blocks.isPlaceable(inventory.getItem(it)) }
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.isOnIsland(): Boolean {
    val here = self.position()
    return here.horizontalDistanceTo(team.spawn) < Activities.ISLAND + 2 ||
        ownGenerator(Currency.IRON)?.let { here.horizontalDistanceTo(it.position) < 4 } == true
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.away(): Double =
    if (isOnIsland()) 0.0 else minOf(1.0, self.position().horizontalDistanceTo(team.spawn) / 60)

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.isNobodyHome(): Boolean = team.members.none { mate ->
    mate !== self && mate.isAlive && !mate.isSpectator && mate.level() === self.level() &&
        mate.position().horizontalDistanceTo(team.spawn) < Activities.ISLAND + 2
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.leaders(): List<Player> =
    team.members.filter { it !== self && game.isLeader(it) && !it.isSpectator && it.level() === self.level() }

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.eyes(): Vec3 = self.eyePosition

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.look(point: Vec3) {
    agent.body.look(ViewRotation.fromVector(point.subtract(eyes())), LookPurpose.AIM)
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.teamNamed(name: String?): BedWarsTeam? = senses.teams.firstOrNull { it.name == name }
