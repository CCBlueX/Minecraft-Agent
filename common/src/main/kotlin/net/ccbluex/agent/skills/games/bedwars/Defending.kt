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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.isSeen
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.games.TravelStep
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.skills.games.holdWeapon
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.isSolid
import kotlin.math.hypot

private const val PLACE_REACH = 4.5
private const val PLACE_TICKS = 4
private const val SKIP_TICKS = 100
private const val RETRY_TICKS = 1200
private const val INTERCEPT_TICKS = 20
private const val LANDING_STEP = 0.5
private val STAND_HEIGHTS = intArrayOf(0, -1, -2, 1)

/**
 * COVER: places the bed defence block by block, or gets the blocks for it, until none is left for the agent.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.cover() {
    while (coverOnce("Covering the bed") { true }) waitTicks(1)
}

/**
 * Places the agent's next bed defence block while [still] holds, or takes a step towards blocks for it when [canShop]
 * allows leaving the bed; false when there is none left to place right now.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Activities.coverOnce(text: String, canShop: Boolean = true, still: () -> Boolean): Boolean {
    if (!team.isBedAlive) return false
    val spot = plan.nextDefence(level, game, self.position(), ::isSkipping)
    plan.claim(game, spot?.pos)
    if (spot == null) return false
    val fill = when {
        slotOf(blocks(spot.fill)) >= 0 -> spot.fill
        !canShop && slotOf(blocks(Fill.WOOL)) >= 0 -> Fill.WOOL
        canShop -> {
            plan.claim(game, null)
            return obtainBlocks(spot.fill)
        }
        else -> {
            plan.claim(game, null)
            return false
        }
    }
    goal = text
    place(spot.copy(fill = fill), still)
    return true
}

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.isSkipping(pos: BlockPos): Boolean = (skipped[pos] ?: 0L) > tick

/**
 * A spot that fails again (out of reach, someone in the way) is left alone for longer each time; [reason] goes to
 * the debug log.
 *
 * @agent claude-opus-5-5
 */
internal fun Activities.skip(pos: BlockPos, reason: String) {
    val times = (failures[pos] ?: 0) + 1
    failures[pos] = times
    skipped[pos] = tick + if (times < 2) SKIP_TICKS.toLong() else RETRY_TICKS.toLong() * times
    plan.failed(pos)
    agent.logger.debug("Defence block {} skipped: {}", pos, reason)
}

/**
 * Places the defence block of [spot] against its support: walks to a cell in reach outside the defence until the
 * face it goes against shows, looks at it, and places once the last placement is far enough back.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Activities.place(spot: Spot, still: () -> Boolean) {
    val target = spot.pos
    support(level, target) ?: return skip(target, "no support")
    val face = approach(target, still) ?: return
    val against = target.relative(face)
    val side = face.opposite
    val point = agent.seenPoint(against, side) ?: return skip(target, "out of sight")
    look(point)
    while (tick < placeAt) {
        agent.takeMovement()
        waitTicks(1)
        if (!still() || !isOpen(level, target) || !isInPlacingReach(target)) return
        look(point)
    }
    val slot = slotOf(blocks(spot.fill))
    if (slot < 0) return
    val hotbar = agent.hold(slot)
    try {
        if (!still() || !isOpen(level, target) || !isInPlacingReach(target)) return
        placeAt = tick + PLACE_TICKS
        val hit = agent.aimAt(against, side, hotbar)
        agent.body.selectHotbarSlot(hotbar)
        if (hit == null) {
            skip(target, "aim missed $against $side")
        } else if (!agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)) {
            skip(target, "click refused $against $side")
        }
    } finally {
        agent.body.releaseHotbarSlot()
    }
}

/**
 * Walks towards a cell in reach of [target] until the face of a support towards it shows, never one behind another
 * block; that support's side, or null once [still] fails or the way or the view stays blocked.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Activities.approach(target: BlockPos, still: () -> Boolean): Direction? {
    while (true) {
        if (!still() || !isOpen(level, target)) return null
        if (isInPlacingReach(target)) {
            support(level, target) { agent.seenPoint(target.relative(it), it.opposite) != null }?.let { return it }
        }
        when (travel.walk(agent, standFor(target), 0.3)) {
            TravelStep.BLOCKED -> return null.also { skip(target, "no way") }
            TravelStep.ARRIVED -> return null.also { skip(target, "no support in sight from ${self.position()}") }
            TravelStep.MOVING -> waitTicks(1)
        }
    }
}

private fun Activities.isInPlacingReach(target: BlockPos): Boolean {
    val feet = self.blockPosition()
    return feet != target && feet.above() != target && eyes().distanceTo(Vec3.atCenterOf(target)) <= PLACE_REACH
}

/**
 * The nearest cell to stand in within reach of [target] that shows the face of a support towards it, outside the
 * defence layers up to the target's, so the agent never walls itself in; the team spawn without one.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Activities.standFor(target: BlockPos): Vec3 {
    val here = self.position()
    val eyeHeight = self.eyeHeight.toDouble()
    var best: BlockPos? = null
    var bestDistance = Double.MAX_VALUE
    for (dx in -3..3) {
        for (dz in -3..3) {
            val horizontal = hypot(dx.toDouble(), dz.toDouble())
            if (horizontal < 1.5 || horizontal > 2.9) continue
            val feet = bestStandColumn(target, dx, dz, eyeHeight) ?: continue
            val distance = Vec3.atBottomCenterOf(feet).distanceToSqr(here)
            if (distance < bestDistance) {
                best = feet
                bestDistance = distance
            }
        }
    }
    return best?.let(Vec3::atBottomCenterOf) ?: team.spawn
}

private fun Activities.bestStandColumn(target: BlockPos, dx: Int, dz: Int, eyeHeight: Double): BlockPos? {
    val terrain = terrain()
    for (dy in STAND_HEIGHTS) {
        val feet = target.offset(dx, dy, dz)
        val blocked = plan.isInTheWay(feet, target) || plan.isInTheWay(feet.above(), target)
        if (blocked || !terrain.isStandable(feet)) continue
        return if (showsSupport(target, feet, eyeHeight)) feet else null
    }
    return null
}

private fun Activities.showsSupport(target: BlockPos, feet: BlockPos, eyeHeight: Double): Boolean {
    val eye = Vec3.atBottomCenterOf(feet).add(0.0, eyeHeight, 0.0)
    return support(level, target) { side ->
        val face = Vec3.atCenterOf(target).add(side.unitVec3.scale(0.5))
        level.isSeen(eye, face, target.relative(side), side.opposite, self)
    } != null
}

/**
 * DEFEND, while the alarm holds: home first, then waiting where the intruder lands, covering the bed, or watching
 * by it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Activities.defend() {
    while (true) {
        val enemy = intruder ?: return
        val name = enemy.scoreboardName
        val alarm = { intruder === enemy && isOnIsland() }
        when {
            !isOnIsland() -> {
                goal = "$name is at our base, heading home"
                wayHome.heading(tick, self.position().distanceTo(team.spawn))
                travel.bridgeTo(agent, team.spawn, 3.0, tick)
            }
            intercept(enemy) -> Unit
            coverOnce("$name is coming, covering the bed", canShop = false, still = alarm) -> Unit
            else -> watch(enemy)
        }
        waitTicks(1)
    }
}

/**
 * One tick by the bed, weapon out, facing [enemy].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Activities.watch(enemy: Player) {
    goal = "Watching for ${enemy.scoreboardName}"
    plan.bridge(game, null)
    val spot = bedGuardSpot()
    if (self.position().horizontalDistanceTo(spot) > 1.5) {
        travel.walk(agent, spot, 1.0)
    } else {
        agent.takeMovement()
        agent.holdWeapon()
        look(enemy.eyePosition)
    }
}

/**
 * Three blocks from the bed toward the spawn.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Activities.bedGuardSpot(): Vec3 {
    val bed = team.bed?.let(Vec3::atBottomCenterOf) ?: return team.spawn
    val towards = team.spawn.subtract(bed).horizontal()
    if (towards.lengthSqr() < 1.0E-3) return team.spawn
    return bed.add(towards.normalize().scale(3.0))
}

/**
 * Gets ready for [enemy] on the way while it is the intruder: a careful agent covers the bed first while there is
 * time and blocks, then it waits with its sword where the enemy has to land, the spot of its island nearest them.
 * False when that spot is off the island.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Activities.intercept(enemy: Player): Boolean {
    val name = enemy.scoreboardName
    say(Callout.Incoming(name))
    var spot: Vec3? = null
    var spotAt = 0L
    try {
        while (intruder === enemy && isOnIsland()) {
            val far = enemy.position().distanceTo(threats.base(team)) > GUARD_RANGE
            val careful = team.isBedAlive && far && traits.caution > 0.4
            if (careful && coverOnce("$name is coming, covering the bed", canShop = false) { intruder === enemy }) {
                waitTicks(1)
                continue
            }
            val landing = spot?.takeIf { tick - spotAt < INTERCEPT_TICKS } ?: landing(enemy.position()).also {
                spot = it
                spotAt = tick
            }
            if (landing.horizontalDistanceTo(team.spawn) > Activities.ISLAND + 6) return false
            val cut = enemyBridgeBlock(enemy.position())
            if (cut != null && enemy.position().distanceTo(Vec3.atCenterOf(cut)) > 2.5 &&
                eyes().distanceTo(Vec3.atCenterOf(cut)) <= 4.5
            ) {
                plan.bridge(game, null)
                goal = "Cutting $name's bridge"
                dig(cut)
                waitTicks(1)
                continue
            }
            stopDigging()
            plan.bridge(game, null)
            goal = "Waiting for $name"
            if (self.position().horizontalDistanceTo(landing) > 1) {
                travel.walk(agent, landing, 0.8)
            } else {
                agent.takeMovement()
                agent.holdWeapon()
                look(enemy.eyePosition)
            }
            waitTicks(1)
        }
        return true
    } finally {
        stopDigging()
    }
}

/**
 * Three blocks inside the last point with island ground under it on the straight way from the base toward [toward]:
 * by the edge of the island an enemy coming that way lands on, with ground behind the agent to take a hit. A bridge
 * the enemy built is not island.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Activities.landing(toward: Vec3): Vec3 {
    val from = threats.base(team)
    val way = toward.subtract(from).horizontal()
    val length = way.length()
    if (length < LANDING_STEP) return from
    val step = way.scale(LANDING_STEP / length)
    var ground = 0.0
    var walked = 0.0
    while (walked < length) {
        walked += LANDING_STEP
        val point = from.add(step.scale(walked / LANDING_STEP))
        if (WayCost.isVoidBelow(terrain(), point.x, point.y + 0.5, point.z)) break
        if (walked > 4 && senses.isPlayerPlaced(BlockPos.containing(point).below())) break
        ground = walked
    }
    val inside = (ground - 3.0).coerceAtLeast(0.0)
    return Vec3.atBottomCenterOf(BlockPos.containing(from.add(step.scale(inside / LANDING_STEP))))
}

/**
 * The first bridge block a player placed beyond the island's ground on the straight way from the base toward
 * [toward] within `y-1..y+4`, where an enemy's bridge joins the island; null for none.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.enemyBridgeBlock(toward: Vec3): BlockPos? {
    val from = threats.base(team)
    val way = toward.subtract(from).horizontal()
    val length = way.length()
    if (length < LANDING_STEP) return null
    val step = way.scale(LANDING_STEP / length)
    var walked = 0.0
    while (walked < length) {
        walked += LANDING_STEP
        val basePos = BlockPos.containing(from.add(step.scale(walked / LANDING_STEP)))
        if (walked > 4) {
            val placed = (basePos.y - 1..basePos.y + 4)
                .map { y -> BlockPos(basePos.x, y, basePos.z) }
                .firstOrNull { senses.isPlayerPlaced(it) && level.isSolid(it) }
            if (placed != null) return placed
        }
        val anySolid = (basePos.y - 1..basePos.y + 4).any { y -> level.isSolid(BlockPos(basePos.x, y, basePos.z)) }
        if (!anySolid && WayCost.isVoidBelow(terrain(), basePos.x + 0.5, basePos.y + 0.5, basePos.z + 0.5)) {
            return null
        }
    }
    return null
}
