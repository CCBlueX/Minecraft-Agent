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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items
import java.util.Locale

/**
 * Casts and lights a nether portal within [radius] blocks with a water bucket and building blocks, one place of
 * [PortalFrames.findSites] after the other until one works.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.castNetherPortal(radius: Int = 24): PortalResult {
    val reasons = ArrayList<String>()
    for (site in PortalFrames.findSites(body.level, body.player.blockPosition(), radius)) {
        val result = castNetherPortal(site, radius)
        if (result !is PortalResult.Failed) return result
        reasons += "${site.kind.name.lowercase(Locale.ROOT).replace('_', ' ')}: ${result.reason}"
        listener.step("gave up a portal, ${reasons.last()}")
    }
    return PortalResult.Failed(
        reasons.joinToString().ifEmpty { "no frame and no lava within $radius blocks" },
    )
}

/**
 * Completes the frame at [site] the way its [PortalSite.kind] asks for, carried obsidian first, with lava from within
 * [lavaRadius] blocks, and lights it when it carries an igniter.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.castNetherPortal(site: PortalSite, lavaRadius: Int = 24): PortalResult {
    if (site.isLit(body.level)) return PortalResult.Lit(site)
    placeCarriedObsidian(site)
    if (!site.isFrameComplete(body.level)) {
        val cast = when (site.kind) {
            PortalKind.RAVINE -> RavineCast(this, site, lavaRadius)
            PortalKind.ROCK -> RockCast(this, site, lavaRadius)
            PortalKind.PILLAR -> PillarCast(this, site, lavaRadius)
        }
        cast.cast()?.let { return PortalResult.Failed(it) }
    }
    if (!site.isFrameComplete(body.level)) return PortalResult.Failed("the frame has gaps after the cast")
    return if (lightNetherPortal(site)) PortalResult.Lit(site) else PortalResult.Built(site)
}

/**
 * Lets water drain from [site]'s 2 by 3 opening, clears stray blocks out of it and ignites it with flint and steel or a
 * fire charge.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.lightNetherPortal(site: PortalSite): Boolean {
    val level = body.level
    if (site.isLit(level)) return true
    if (!site.isFrameComplete(level)) return false
    tickConditional(DRAIN_TICKS) { site.interior.all { level.getFluidState(it).isEmpty } }
    for (cell in site.interior) {
        val state = level.getBlockState(cell)
        if (state.isAir || state.`is`(Blocks.NETHER_PORTAL) || dig(cell, forDrops = false)) continue
        goTo(Vec3.atBottomCenterOf(site.standPos), 1.0)
        if (!dig(cell, forDrops = false)) {
            listener.step("could not clear $state out of the frame at ${cell.toShortString()}")
            return false
        }
    }
    val igniter = slotOfItem(Items.FLINT_AND_STEEL) ?: slotOfItem(Items.FIRE_CHARGE) ?: return false
    val targets = site.bottom.sortedByDescending { if (seenPoint(it, Direction.UP) != null) 1 else 0 }
    return targets.any { floor -> useItemOn(igniter, floor, Direction.UP) { site.isLit(level) } }
}

/**
 * Walks into an active nether portal at [portalPos] (or the nearest lit portal within 24 blocks) and waits until the
 * level dimension changes or [timeoutTicks] elapses.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.enterNetherPortal(portalPos: BlockPos? = null, timeoutTicks: Int = 200): Boolean {
    val startDimension = body.level.dimension()
    val playerPos = body.player.blockPosition()
    var target = portalPos ?: nearestPortalEntry(playerPos) ?: return false
    while (body.level.getBlockState(target.below()).`is`(Blocks.NETHER_PORTAL)) {
        target = target.below()
    }
    if (goTo(Vec3.atBottomCenterOf(target), 0.55) != Ending.ARRIVED) return false
    val timedOut = tickConditional(timeoutTicks) {
        takeMovement()
        !body.player.isAlive || body.level.dimension() != startDimension
    }
    return !timedOut && body.level.dimension() != startDimension
}

private fun Agent.nearestPortalEntry(playerPos: BlockPos): BlockPos? {
    val level = body.level
    val portals = level.nearestBlocks(playerPos, 24, 12, 16) { pos, state ->
        state.`is`(Blocks.NETHER_PORTAL) && !level.getBlockState(pos.below()).`is`(Blocks.NETHER_PORTAL)
    }
    if (portals.isEmpty()) return PortalFrames.findLitPortal(level, playerPos)
    return portals.minByOrNull { cell ->
        val dryApproach = Direction.Plane.HORIZONTAL.any { dir ->
            val shore = cell.relative(dir)
            level.getBlockState(shore.below()).isFaceSturdy(level, shore.below(), Direction.UP) &&
                level.getFluidState(shore).isEmpty
        }
        cell.distSqr(playerPos) + if (dryApproach) 0.0 else 16.0
    }
}

/**
 * Two columns of flowing water feed each other for a while after their source is gone.
 */
private const val DRAIN_TICKS = 200
