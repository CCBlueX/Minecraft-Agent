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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.mine
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.night.climbOut
import net.ccbluex.agent.skills.night.isUnderground
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.entity.Player
import java.util.function.BooleanSupplier

/**
 * Result of attempting to loot a death grave.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface GraveOutcome {

    /**
     * Looted the grave and gained [itemsGained] items.
     *
     * @agent gemini-4-neon
     */
    public data class Recovered(public val itemsGained: Int) : GraveOutcome

    /**
     * Permanently gave up on the grave for [reason] (lava death, expired or retry limit).
     *
     * @agent gemini-4-neon
     */
    public data class Skipped(public val reason: String) : GraveOutcome

    /**
     * Deferred recovery because hostile mobs guard the grave site.
     *
     * @agent gemini-4-neon
     */
    public data object HostilesNearby : GraveOutcome

    /**
     * Could not reach or teleport to the grave right now (for example while combat-tagged).
     *
     * @agent gemini-4-neon
     */
    public data object Deferred : GraveOutcome

    /**
     * Reached the grave area but found or looted nothing.
     *
     * @agent gemini-4-neon
     */
    public data object Failed : GraveOutcome
}

/**
 * Death-grave recovery supporting command menus, hostile checks, container looting, grave-block mining and escaping
 * underground graves.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Graves {

    private val GRAVE_BLOCKS = setOf("minecraft:player_head", "minecraft:player_wall_head", "minecraft:chest")
    private const val TELEPORT_DISTANCE = 24.0
    private const val WALK_MAX_DISTANCE = 160.0

    /**
     * Returns a permanent skip reason when [grave] should be abandoned, or null if recovery should proceed.
     */
    @JvmStatic
    public fun skipReason(grave: Grave, nowMillis: Long, tries: Int, options: GraveOptions): String? = when {
        grave.causedByLava -> "lava death"
        tries >= options.maxTries -> "max retries"
        nowMillis - grave.createdAtMillis > options.maxAgeMillis -> "expired"
        else -> null
    }

    /**
     * Attempts to recover [Senses.activeGrave], teleporting via the server's graves menu when far away, checking for
     * hostile mobs before looting, emptying the grave container or mining the grave head, and climbing out when
     * stranded underground.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun recover(
        agent: Agent,
        senses: Senses,
        options: Options = Options(),
        tries: Int = 0,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): GraveOutcome {
        val grave = senses.activeGrave ?: return GraveOutcome.Skipped("none")
        val skip = skipReason(grave, senses.clockMillis, tries, options.grave)
        if (skip != null) {
            senses.onGraveCleared(grave)
            return GraveOutcome.Skipped(skip)
        }
        val near = if (senses.isCombatTagged || abort.asBoolean) {
            null
        } else {
            approachGrave(agent, senses, grave, options, abort)
        }
        return when {
            near == null -> GraveOutcome.Deferred
            hasHostilesNear(agent, near, options.grave.hostileCheckRange) -> GraveOutcome.HostilesNearby
            else -> finishGraveRecovery(agent, senses, grave, near, options)
        }
    }

    private suspend fun finishGraveRecovery(
        agent: Agent,
        senses: Senses,
        grave: Grave,
        near: BlockPos,
        options: Options,
    ): GraveOutcome {
        val outcome = lootGraveBlock(agent, senses, grave, near)
        if (agent.isUnderground()) {
            val homeCmd = senses.commands.teleport.home
            val escapedHome = homeCmd != null &&
                Teleports.teleport(agent, senses, homeCmd, options = options.teleport) is TeleportOutcome.Arrived
            if (!escapedHome) agent.climbOut()
        }
        return outcome
    }

    private suspend fun approachGrave(
        agent: Agent,
        senses: Senses,
        grave: Grave,
        options: Options,
        abort: BooleanSupplier,
    ): BlockPos? {
        val player = agent.body.player
        val target = Vec3.atBottomCenterOf(grave.pos)
        if (target.closerThan(player.position(), TELEPORT_DISTANCE)) {
            if (!target.closerThan(player.position(), 4.0)) agent.goTo(target, 3.0)
            return grave.pos
        }
        val gravesCmd = senses.commands.utility.graves
        if (gravesCmd != null) {
            val outcome = Teleports.teleport(
                agent = agent,
                senses = senses,
                command = gravesCmd,
                menuSteps = senses.commands.utility.gravesMenu,
                options = options.teleport,
                hitOccurred = abort,
            )
            if (outcome is TeleportOutcome.Arrived) return player.blockPosition()
        }
        if (target.closerThan(player.position(), WALK_MAX_DISTANCE)) {
            agent.goTo(target, 3.0)
            if (target.closerThan(player.position(), 8.0)) return grave.pos
        }
        return null
    }

    private suspend fun lootGraveBlock(
        agent: Agent,
        senses: Senses,
        grave: Grave,
        near: BlockPos,
    ): GraveOutcome {
        val level = agent.body.level
        val block = level.nearestBlocks(near, 4, 4, 1) { _, state -> state.block.id in GRAVE_BLOCKS }.firstOrNull()
        if (block == null) {
            if (near.closerThan(grave.pos, 8.0)) senses.onGraveCleared(grave)
            return GraveOutcome.Failed
        }
        val before = countCarried(agent.body.player)
        emptyGraveMenu(agent, block)
        val unchanged = countCarried(agent.body.player) == before
        if (unchanged && level.getBlockState(block).block.id in GRAVE_BLOCKS) agent.mine(block, forDrops = false)
        val gained = (countCarried(agent.body.player) - before).coerceAtLeast(0)
        val gone = level.getBlockState(block).block.id !in GRAVE_BLOCKS
        if (gained > 0 || gone) {
            senses.onGraveCleared(grave)
            return GraveOutcome.Recovered(gained)
        }
        return GraveOutcome.Failed
    }

    private suspend fun emptyGraveMenu(agent: Agent, block: BlockPos) {
        if (!agent.useBlock(block) { agent.body.containerMenu != null }) return
        agent.body.containerMenu?.let { menu ->
            menu.slots.filter { !it.isPlayerInventory && !it.item.isEmpty }
                .forEach { slot -> agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE) }
        }
        waitTicks(3)
        if (agent.body.containerMenu != null) agent.body.closeContainer()
    }

    private fun hasHostilesNear(agent: Agent, near: BlockPos, range: Double): Boolean =
        agent.body.level.getEntitiesOfClass(Mob::class.java, AABB(near).inflate(range)) {
            it.isAlive && it is Enemy
        }.isNotEmpty()

    private fun countCarried(player: Player): Int {
        val inventory = player.inventory
        var total = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) total += inventory.getItem(slot).count
        return total
    }
}
