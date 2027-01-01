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

package net.ccbluex.agent.skills.loot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.fits
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockEntityType

/**
 * The built-in [Loot]: walks within reach of the chest, aims at it and clicks it until its menu opens (at most
 * [MAX_CLICKS], [SCREEN_TICKS] apart, never while eating), then takes one wanted stack every [TAKE_TICKS] and closes
 * the chest once nothing in it is wanted. A chest it cannot finish within [CHEST_TICKS] is given up until the refill.
 * A tick without [open] for the chest lets go of it, so a game mode that keeps away from players or backs off walks
 * there rather than to the chest.
 *
 * From LiquidBounce: [Chests.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Chests.kt#L68-L74), [Chests.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Chests.kt#L267-L290)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Looting(override val chests: Chests, private val wanted: Wanted) : Loot {

    private var chest: BlockPos? = null
    private var asked = false
    private var since = 0L
    private var clicks = 0
    private var clickedAt = NEVER
    private var openedAt = NEVER
    private var lastTakenSlot = -1
    private var lastTakenCount = 0
    private var failedTakes = 0

    override val isLooting: Boolean
        get() = chest != null

    /** @agent gemini-4-neon */
    override fun open(chest: BlockPos): Boolean {
        if (chest == this.chest) {
            asked = true
            return true
        }
        if (chests.isOpened(chest)) return false
        chests.add(chest)
        this.chest = chest.immutable()
        asked = true
        clicks = 0
        clickedAt = NEVER
        openedAt = NEVER
        since = NEVER
        lastTakenSlot = -1
        lastTakenCount = 0
        failedTakes = 0
        return true
    }

    /**
     * Whether the chest was asked for since the last tick; the next tick needs another [open].
     */
    internal fun stillWanted(): Boolean {
        val wanted = asked
        asked = false
        if (!wanted) chest = null
        return wanted
    }

    /** @agent gemini-4-neon */
    override fun tick(agent: Agent) {
        val pos = chest ?: return
        val busy = agent.skills.fight?.target != null || agent.skills.voidRescue?.isRescuing == true
        if (busy || !stillWanted()) {
            chest = null
            asked = false
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            return
        }
        val body = agent.body
        if (since == NEVER) since = agent.ticks
        val blockEntity = body.level.getBlockEntity(pos)
        if (blockEntity != BlockEntityType.CHEST && blockEntity != BlockEntityType.CONTAINER) {
            giveUp(agent, pos, "no container")
            return
        }
        if (agent.ticks - since > CHEST_TICKS) {
            giveUp(agent, pos, "took too long")
            return
        }
        if (openedAt != NEVER) {
            agent.takeMovement()
            takeOne(agent, pos)
        } else {
            approachAndOpen(agent, pos)
        }
    }

    private fun approachAndOpen(agent: Agent, pos: BlockPos) {
        val body = agent.body
        val center = Vec3.atCenterOf(pos)
        val eyes = body.player.eyePosition
        val seen = agent.seenPoint(pos, null)
        if (eyes.distanceToSqr(center) > REACH * REACH || seen == null) {
            agent.walkTo(center, WALK_RADIUS)
            return
        }
        agent.takeMovement()
        body.look(ViewRotation.fromVector(seen.subtract(eyes)), LookPurpose.AIM)

        if (body.containerMenu != null && clicks > 0 && agent.ticks - clickedAt <= SCREEN_TICKS) {
            openedAt = agent.ticks
            return
        }
        val coolingDown = agent.ticks - clickedAt < SCREEN_TICKS || agent.skills.eat?.wantsToEat == true
        if (coolingDown) return
        if (clicks >= MAX_CLICKS) {
            giveUp(agent, pos, "no menu after $clicks clicks")
        } else {
            val hit = agent.sentHit(pos, null) ?: return
            agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
            clicks++
            clickedAt = agent.ticks
        }
    }

    private fun takeOne(agent: Agent, pos: BlockPos) {
        val body = agent.body
        val menu = body.containerMenu
        if (menu == null) {
            done(agent, pos)
            return
        }
        if ((agent.ticks - openedAt) % TAKE_TICKS != 0L) return
        val player = body.player
        val slot = menu.slots.indexOfFirst {
            !it.isPlayerInventory && wanted.wants(player, it.item) && player.inventory.fits(it.item)
        }
        if (slot < 0) {
            body.closeContainer()
            done(agent, pos)
            return
        }
        val itemCount = menu.slots[slot].item.count
        if (slot == lastTakenSlot && itemCount == lastTakenCount) {
            if (++failedTakes >= MAX_FAILED_TAKES) {
                giveUp(agent, pos, "stuck taking slot $slot")
                return
            }
        } else {
            lastTakenSlot = slot
            lastTakenCount = itemCount
            failedTakes = 0
        }
        body.takeFromContainer(slot)
    }

    private fun done(agent: Agent, pos: BlockPos) {
        chests.opened(pos)
        chest = null
        agent.listener.looted(pos)
    }

    private fun giveUp(agent: Agent, pos: BlockPos, reason: String) {
        if (agent.body.containerMenu != null) agent.body.closeContainer()
        chests.giveUp(pos)
        chest = null
        agent.logger.debug("Gave up on chest {}: {}", pos, reason)
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE / 2
        const val REACH = 4.0
        const val WALK_RADIUS = 2.0
        const val SCREEN_TICKS = 10
        const val MAX_CLICKS = 4
        const val MAX_FAILED_TAKES = 3
        const val TAKE_TICKS = 5
        const val CHEST_TICKS = 12 * 20
    }
}
