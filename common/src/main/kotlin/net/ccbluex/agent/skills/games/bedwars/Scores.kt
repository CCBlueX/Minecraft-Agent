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
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Wishes
import net.ccbluex.agent.world.entity.Player
import java.util.EnumMap
import java.util.Random

/**
 * The facts of the round a think weighs, with [intruder] the enemy at or coming for the base.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.facts(intruder: Player?): Facts {
    val spot = if (team.isBedAlive) plan.nextDefence(level, game, self.position(), ::isSkipping) else null
    val coverOffer = spot?.let { defenceOffer(it.fill) }
    val hasCoverBlocks = spot != null && slotOf(blocks(spot.fill)) >= 0
    val wish = nextWish()
    val wanted = wantedUpgrade()
    val buy = upgradeToBuy()
    val target = rushTarget()
    val brawl = threats.brawl(self, team)
    return Facts(
        seconds = senses.matchSeconds,
        bedAlive = team.isBedAlive,
        away = away(),
        current = activity,
        setOut = setOut,
        coverLayer = spot?.layer?.takeIf { coverOffer != null || hasCoverBlocks },
        hasCoverBlocks = hasCoverBlocks,
        affordsCoverBlocks = affords(coverOffer),
        coverers = plan.count(Activity.COVER, game),
        openSpots = plan.openSpots(level),
        intruderDistance = intruder?.position()?.distanceTo(threats.base(team)),
        defenders = plan.count(Activity.DEFEND, game),
        intruders = threats.intruders(self, team),
        nobodyHome = isNobodyHome(),
        almostThere = isAlmostThere(),
        wishUrgency = wish?.urgency,
        wishIsWool = wish != null && isWool(wish),
        affordsWish = wish != null && affords(offer(wish)),
        diamondTrip = wanted != null && tick >= (oreAgainAt[Currency.DIAMOND] ?: 0L) &&
            neutralGenerator(Currency.DIAMOND) != null,
        diamondMates = plan.count(Activity.DIAMONDS, game),
        enoughDiamonds = wanted != null && count(Currency.DIAMOND) >= wanted.price,
        hasSword = hasSword(),
        emeraldTrip = tick >= (oreAgainAt[Currency.EMERALD] ?: 0L) && neutralGenerator(Currency.EMERALD) != null,
        emeraldMates = plan.count(Activity.EMERALDS, game),
        emeralds = count(Currency.EMERALD),
        hasIronSword = hasIronSword(),
        hasChainArmor = hasChainArmor(),
        upgradeIsWanted = buy?.let { it.upgrade == wanted?.upgrade },
        hasRushTarget = target != null,
        rushTargetAvoided = target != null && (avoided[target.name] ?: 0L) > tick,
        rushTargetIsWeak = target?.bed?.let { bed ->
            !threats.isCovered(self, bed) || target.members.none { it.position().distanceTo(Vec3.atCenterOf(bed)) < 8 }
        } == true,
        wool = count(Wishes.WOOL),
        hasPrey = tick >= huntAgainAt && threats.prey(self, team) { !isIgnored(it) } != null,
        hunters = plan.count(Activity.HUNT, game),
        brawlDistance = brawl?.let { self.distanceTo(it.enemy).toDouble() },
        brawlMateIsReal = brawl != null && !senses.isBot(brawl.mate),
        strategy = strategy,
    )
}

/**
 * What each activity it could take up is worth, about 0 to 1.5; one it cannot do is left out.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun scores(f: Facts, t: Traits): Map<Activity, Double> {
    val scores = EnumMap<Activity, Double>(Activity::class.java)
    coverScore(f, t)?.let { scores[Activity.COVER] = it }
    defendScore(f, t)?.let { scores[Activity.DEFEND] = it }
    gearScore(f, t)?.let { scores[Activity.GEAR] = it }
    scores[Activity.GATHER] = 0.15 + 0.2 * t.greed - 0.4 * f.away - if (f.bedAlive) 0.0 else 0.3
    diamondScore(f, t)?.let { scores[Activity.DIAMONDS] = it }
    emeraldScore(f, t)?.let { scores[Activity.EMERALDS] = it }
    f.upgradeIsWanted?.let { wanted ->
        scores[Activity.UPGRADE] = (if (wanted) 0.95 else 0.5) + 0.2 * t.greed - 0.4 * f.away
    }
    rushScore(f, t)?.let { scores[Activity.RUSH] = it }
    huntScore(f, t)?.let { scores[Activity.HUNT] = it }
    f.brawlDistance?.let { distance ->
        scores[Activity.HELP] = 0.6 + 0.3 * (1 - t.caution) + 0.2 * t.aggression +
            (if (f.brawlMateIsReal) 0.25 else 0.0) - distance / 50
    }
    if (f.strategy == Strategy.HOLD_BASE) scores.keys.removeAll(AWAY_ACTIVITIES)
    return scores
}

private fun coverScore(f: Facts, t: Traits): Double? {
    val layer = f.coverLayer ?: return null
    var score = (if (layer == 1) 0.5 else 0.2) + 0.55 * t.caution + if (f.seconds < 90) 0.3 else 0.0
    if (layer == 1 && f.seconds < 60) score += 0.5
    if (layer > 1 && f.seconds < HARD_COVER_SECONDS) {
        score += 0.6
    } else if (layer > 1 && !f.hasCoverBlocks && !f.affordsCoverBlocks) {
        score -= 0.3
    }
    if (f.coverers >= maxOf(1, f.openSpots / COVER_SHARE)) score -= 0.45
    if (f.intruderDistance != null && f.intruderDistance > GUARD_RANGE) score += 0.3
    return score - 0.6 * f.away
}

private fun defendScore(f: Facts, t: Traits): Double? {
    val distance = f.intruderDistance ?: return null
    var score = (if (f.bedAlive) 1.15 else 0.6) + (if (distance < GUARD_RANGE) 0.25 else 0.0) + 0.2 * t.caution
    score -= f.away * (1.4 - 0.6 * t.caution)
    if (f.current == Activity.RUSH && f.setOut && f.away > 0.25 && !f.nobodyHome) score -= 0.3
    if (f.defenders >= f.intruders) score -= 0.4 + 0.2 * (f.defenders - f.intruders)
    if (f.current == Activity.RUSH && f.almostThere) score -= 0.2 + 0.5 * t.aggression
    return score
}

private fun gearScore(f: Facts, t: Traits): Double? {
    val urgency = f.wishUrgency ?: return null
    val later = if (f.wishIsWool) 0.0 else minOf(0.3, f.seconds / 600.0)
    val bedlessNeed = if (!f.bedAlive && !f.wishIsWool && (!f.hasSword || !f.hasChainArmor)) 0.35 else 0.0
    val afford = if (f.affordsWish) 0.35 else -0.15
    return urgency + later + 0.1 * t.caution + afford + bedlessNeed - 0.5 * f.away
}

private fun diamondScore(f: Facts, t: Traits): Double? {
    if (!f.diamondTrip) return null
    var score = 0.2 + 0.6 * t.greed + if (f.seconds < 25) -0.35 else 0.0
    if (f.diamondMates > 0) score -= 0.35
    if (f.enoughDiamonds) score -= 0.6
    if (!f.hasSword && f.seconds > 60) score -= 0.15
    return score
}

private fun emeraldScore(f: Facts, t: Traits): Double? {
    if (f.seconds <= 150 || !f.emeraldTrip) return null
    var score = 0.1 + 0.5 * t.greed + if (f.seconds > 360) 0.15 else 0.0
    if (f.emeraldMates > 0) score -= 0.35
    if (f.emeralds >= ENOUGH_EMERALDS) score -= 0.5
    if (!f.hasIronSword && !f.hasChainArmor) score -= 0.2
    return score
}

/**
 * @agent gemini-4-neon
 */
private fun rushScore(f: Facts, t: Traits): Double? {
    if (!f.hasRushTarget) return null
    var score = 0.25 + 0.7 * t.aggression + rushTimeBonus(f, t)
    if (f.bedAlive && f.nobodyHome) score -= 0.35 * t.caution
    if (!f.hasSword && f.seconds > 90) score -= 0.15
    if (f.rushTargetAvoided) score -= 0.5
    if (f.current == Activity.RUSH && f.setOut) score += 0.15
    if (f.rushTargetIsWeak && !f.rushTargetAvoided && (f.coverLayer == null || f.seconds > HARD_COVER_SECONDS)) {
        score += if (f.wool >= RUSH_WOOL) 0.5 else 0.3
    }
    if (!f.bedAlive && f.hasSword && f.hasChainArmor) score += 0.35
    return score
}

/**
 * @agent gemini-4-neon
 */
private fun rushTimeBonus(f: Facts, t: Traits): Double =
    (if (f.seconds < 60) 0.25 * t.aggression - 0.05 else 0.0) +
        (if (f.seconds > 300) 0.2 else 0.0) +
        if (f.seconds > 600) 0.3 else 0.0

private fun huntScore(f: Facts, t: Traits): Double? {
    if (!f.hasPrey) return null
    val bedlessBoost = if (!f.bedAlive && f.hasSword && f.hasChainArmor) 0.3 else 0.0
    var score = 0.35 + 0.5 * t.aggression + (if (!f.hasRushTarget) 0.45 else 0.0) + bedlessBoost
    if (f.hasRushTarget && f.hunters > 0) score -= 0.2
    return score
}

/**
 * The activity a think settles on, with its final score: each score plus the agent's taste for it and noise, the
 * current activity a bonus for sticking with it, [finished] left out; GATHER when nothing is left. While [committed],
 * the current activity stays as long as it can still be taken up, whatever else scores.
 *
 * @agent claude-opus-5-5
 */
internal fun choose(
    scores: Map<Activity, Double>,
    taste: Map<Activity, Double>,
    t: Traits,
    current: Activity?,
    finished: Activity?,
    committed: Boolean,
    random: Random,
): Pair<Activity, Double> {
    if (committed && current != null) scores[current]?.let { return current to it + (taste[current] ?: 0.0) }
    var best = Activity.GATHER
    var bestScore = -Double.MAX_VALUE
    for ((activity, base) in scores) {
        if (activity == finished) continue
        var score = base + (taste[activity] ?: 0.0) + random.nextGaussian() * t.noise
        if (activity == current) score += 0.15 + 0.3 * t.patience
        if (score > bestScore) {
            best = activity
            bestScore = score
        }
    }
    return best to bestScore
}

/**
 * Open defence blocks of a layer per agent covering the bed.
 */
internal const val COVER_SHARE = 6

/**
 * Enemies this close to the bed are fought by whoever is at home.
 */
internal const val GUARD_RANGE = 12.0

private const val ENOUGH_EMERALDS = 6

/**
 * Wool that takes it across to a weak bed and back.
 */
private const val RUSH_WOOL = 32

/**
 * Until when an outer layer of the bed's cover comes before the agent's own gear.
 */
private const val HARD_COVER_SECONDS = 120

/**
 * What a [Strategy.HOLD_BASE] agent never leaves home for.
 */
private val AWAY_ACTIVITIES = setOf(Activity.RUSH, Activity.HUNT, Activity.DIAMONDS, Activity.EMERALDS)
