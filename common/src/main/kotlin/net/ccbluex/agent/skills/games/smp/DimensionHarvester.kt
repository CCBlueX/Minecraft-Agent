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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.MobEffects
import java.util.function.BooleanSupplier

/**
 * Live Nether and End resource-harvesting routines backing [PortalSafety.harvestDimensionResources] and [Session]:
 * mines safe Nether quartz/gold veins without breaking into lava, harvests End chorus flowers/plants while guarding
 * void ledges, and hunts nearby Nether blazes with fire-resistance pre-buffs.
 *
 * @agent gemini-4-neon
 */
internal object DimensionHarvester {

    private const val MAX_BLAZE_ENGAGE_TICKS = 60
    private const val BLAZE_MIN_HP = 10f
    private const val REACH_RADIUS = 2.8

    suspend fun harvest(
        agent: Agent,
        senses: Senses,
        center: BlockPos,
        range: Double,
        maxTargets: Int,
        abort: BooleanSupplier,
    ): Int {
        val targets = DimensionLoops.findResources(agent.body.level, center, range)
        if (targets.isEmpty()) return 0
        val preferred = DimensionLoops.recommendedKind(agent.body.level.dimension(), senses.economy)
        val ordered = targets.sortedWith(
            compareByDescending<DimensionResourceTarget> { it.kind == preferred }
                .thenBy { it.pos.distSqr(agent.body.player.blockPosition()) },
        )
        var gathered = 0
        var handled = 0
        for (target in ordered) {
            if (handled >= maxTargets || abort.asBoolean || !agent.body.player.isAlive) break
            val delta = when (target.kind) {
                DimensionResourceKind.NETHER_QUARTZ,
                DimensionResourceKind.NETHER_GOLD,
                -> harvestNetherOre(agent, senses, target, abort)
                DimensionResourceKind.END_CHORUS -> harvestEndChorus(agent, senses, target, abort)
                DimensionResourceKind.NETHER_BLAZE -> huntNetherBlaze(agent, target, abort)
                DimensionResourceKind.OVERWORLD_CROPS -> 0
            }
            if (delta > 0) {
                gathered += delta
                handled++
            }
        }
        return gathered
    }

    private suspend fun harvestNetherOre(
        agent: Agent,
        senses: Senses,
        target: DimensionResourceTarget,
        abort: BooleanSupplier,
    ): Int {
        val level = agent.body.level
        if (!senses.canModify(target.pos) || hasAdjacentLava(level, target.pos)) return 0
        if (!isSafeToDig(level, listOf(target.pos), target.pos.below())) return 0
        if (!approachSafely(agent, target.pos, guardVoid = false, abort = abort)) return 0
        val before = agent.body.player.inventory.countItem(target.item)
        if (!agent.dig(target.pos, forDrops = true)) return 0
        waitTicks(2)
        val after = agent.body.player.inventory.countItem(target.item)
        return maxOf(after - before, 1)
    }

    private suspend fun harvestEndChorus(
        agent: Agent,
        senses: Senses,
        target: DimensionResourceTarget,
        abort: BooleanSupplier,
    ): Int {
        val level = agent.body.level
        if (!senses.canModify(target.pos)) return 0
        if (VoidRecovery.isOverVoid(level, target.pos)) return 0
        agent.body.safeWalk = true
        return try {
            if (!approachSafely(agent, target.pos, guardVoid = true, abort = abort)) return 0
            val before = agent.body.player.inventory.countItem(target.item)
            if (!agent.dig(target.pos, forDrops = false)) return 0
            waitTicks(2)
            val after = agent.body.player.inventory.countItem(target.item)
            maxOf(after - before, 1)
        } finally {
            agent.body.safeWalk = false
        }
    }

    private suspend fun huntNetherBlaze(
        agent: Agent,
        target: DimensionResourceTarget,
        abort: BooleanSupplier,
    ): Int {
        val player = agent.body.player
        if (player.health < BLAZE_MIN_HP) return 0
        preBuffFireRes(agent)
        val box = AABB(target.pos).inflate(10.0, 6.0, 10.0)
        val blaze = agent.body.level
            .getEntitiesOfClass(Enemy::class.java, box) { it.isAlive && it.typeId == "minecraft:blaze" }
            .minByOrNull { it.distanceTo(player) } ?: return 0
        val before = player.inventory.countItem(target.item)
        val weaponSlot = player.inventory.bestSlot(GearScore::weaponScore)
        try {
            if (weaponSlot >= 0) {
                val hotbar = agent.body.hold(weaponSlot)
                agent.body.selectHotbarSlot(hotbar)
            }
            for (tick in 0 until MAX_BLAZE_ENGAGE_TICKS) {
                if (abort.asBoolean || !player.isAlive || player.health < BLAZE_MIN_HP || !blaze.isAlive) break
                val dist = blaze.distanceTo(player)
                if (dist > 3.2) {
                    agent.walkTo(blaze.position(), 2.2)
                } else {
                    val aim = ViewRotation.fromVector(blaze.eyePosition.subtract(player.eyePosition))
                    agent.body.look(aim, LookPurpose.AIM)
                    val ready = agent.body.isCombat1_8 || agent.body.attackStrength >= 0.9f
                    if (ready && agent.navigator.canHit(blaze)) {
                        agent.body.attack(blaze)
                        agent.body.swing(InteractionHand.MAIN_HAND)
                    }
                }
                waitTicks(1)
            }
        } finally {
            agent.body.releaseHotbarSlot()
        }
        val after = player.inventory.countItem(target.item)
        return when {
            after > before -> after - before
            !blaze.isAlive -> 1
            else -> 0
        }
    }

    private suspend fun preBuffFireRes(agent: Agent) {
        val player = agent.body.player
        if (player.hasEffect(MobEffects.FIRE_RESISTANCE)) return
        val fireRes = CombatBuffs.findFireResistanceSlot(player) ?: return
        repeat(4) {
            if (player.hasEffect(MobEffects.FIRE_RESISTANCE)) return
            CombatBuffs.applyBuffStep(agent, fireRes.first, fireRes.second)
            waitTicks(1)
        }
    }

    private suspend fun approachSafely(
        agent: Agent,
        pos: BlockPos,
        guardVoid: Boolean,
        abort: BooleanSupplier,
    ): Boolean {
        val player = agent.body.player
        if (pos.closerToCenterThan(player.position(), 3.6)) return true
        if (abort.asBoolean) return false
        if (guardVoid && VoidRecovery.isNearVoidEdge(agent.body.level, player.blockPosition(), radius = 2)) {
            agent.body.safeWalk = true
        }
        agent.goTo(Vec3.atCenterOf(pos), REACH_RADIUS)
        return !abort.asBoolean && pos.closerToCenterThan(player.position(), 4.2)
    }

    private fun hasAdjacentLava(level: Level, pos: BlockPos): Boolean =
        Direction.entries.any { dir -> level.getFluidState(pos.relative(dir)).type == Fluid.LAVA }
}

private const val DIMENSION_HARVEST_RETRY_TICKS = 40L
private const val PRE_PORTAL_STASH_RETRY_TICKS = 40L
private const val BLAZE_HUNT_SAFE_HEALTH = 10f

/**
 * Whether nearby Nether enemies consist solely of blazes while the player is healthy and armed, allowing
 * [DimensionHarvester] to pre-buff fire resistance and hunt them for blaze rods instead of letting `Dangers` hijack
 * the task without fire-resistance prep.
 *
 * @agent gemini-4-neon
 */
internal fun Session.shouldPreferBlazeHarvest(): Boolean {
    if (currentDimension() != Level.NETHER) return false
    val player = agent.body.player
    if (player.health < BLAZE_HUNT_SAFE_HEALTH) return false
    if (player.inventory.bestSlot(GearScore::weaponScore) < 0) return false
    val near = agent.body.level.getEntitiesOfClass(Enemy::class.java, player.boundingBox.inflate(10.0)) { it.isAlive }
    return near.isNotEmpty() && near.all { it.typeId == "minecraft:blaze" }
}

/**
 * Whether dimension-native Nether/End resource targets are available to harvest right now.
 *
 * @agent gemini-4-neon
 */
internal fun Session.hasDimensionResources(): Boolean {
    val dim = currentDimension()
    if (dim == Level.OVERWORLD || ticks < dimensionHarvestRetryAt || freeInventorySlots() <= 2) return false
    return PortalSafety.findDimensionResources(agent.body.level, activeHomeCenter(), options.farm.range).isNotEmpty()
}

/**
 * Harvests Nether quartz/gold/blazes or End chorus nodes around the active home center and counts collected items.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.harvestDimensionResources() {
    val gathered = PortalSafety.harvestDimensionResources(
        agent = agent,
        senses = liveSenses(),
        center = activeHomeCenter(),
        range = options.farm.range,
        maxTargets = 6,
        abort = abortCheck(),
    )
    if (gathered > 0) {
        dimensionResourcesGathered += gathered
    } else {
        dimensionHarvestRetryAt = ticks + DIMENSION_HARVEST_RETRY_TICKS
    }
}

/**
 * Whether the player stands near a Nether or End portal carrying unbanked valuables eligible for pre-portal `/ec`.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsPrePortalStashNow(): Boolean {
    if (ticks < prePortalStashRetryAt || isEffectivelyCombatTagged) return false
    return PortalSafety.needsPrePortalStash(agent, liveSenses())
}

/**
 * Quick-stashes valuables into virtual `/ec` before hopping through a nearby portal.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.quickStashBeforePortal() {
    val moved = PortalSafety.quickStashBeforePortal(agent, liveSenses(), options, abortCheck())
    if (moved > 0) {
        itemsStashed += moved
        prePortalStashes++
        val active = activeStash()
        recordStash(active.copy(stashedItems = active.stashedItems + moved))
    } else {
        prePortalStashRetryAt = ticks + PRE_PORTAL_STASH_RETRY_TICKS
    }
}
