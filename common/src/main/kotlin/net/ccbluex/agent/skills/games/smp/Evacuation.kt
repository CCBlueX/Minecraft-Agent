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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Signal that triggered an emergency base evacuation.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class CompromiseReason {
    RAIDER_NEAR_BASE,
    SEAL_BROKEN,
    CHEST_TAMPERED,
}

/**
 * Detected raid or tampering event on the agent's concealed base.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BaseCompromise(
    public val reason: CompromiseReason,
    public val detail: String,
)

/**
 * Result of executing an emergency base evacuation.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface EvacuationOutcome {

    /**
     * Evacuated valuables, relocated to [newStash] and saved [itemsSaved] items along the way.
     *
     * @agent gemini-4-neon
     */
    public data class Relocated(
        public val newStash: StashState,
        public val itemsSaved: Int,
    ) : EvacuationOutcome

    /**
     * Paused evacuation because of [reason] (such as an active combat tag or teleport cooldown) and should retry.
     *
     * @agent gemini-4-neon
     */
    public data class Deferred(public val reason: String) : EvacuationOutcome

    /**
     * Could not complete relocation because of [reason].
     *
     * @agent gemini-4-neon
     */
    public data class Failed(public val reason: String) : EvacuationOutcome
}

/**
 * Base-compromise detection and emergency raid evacuation: detects untrusted players near the hidden base, broken
 * entrance seals or tampered stash chests, rescues the highest-value chest contents into the ender chest and
 * inventory, waits out combat tags, random-teleports to a fresh region, builds a new sealed vault and overwrites the
 * server home.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Evacuation {

    private const val OBSERVE_RANGE = 48.0
    private const val CHEST_PULL_RANGE = 24.0
    private const val CHEST_RAIDER_CLEARANCE = 6.0

    /**
     * Inspects players and loaded blocks around [stash] and returns a [BaseCompromise] when the hidden base is
     * exposed or tampered with; null when intact.
     */
    @JvmStatic
    public fun detectCompromise(
        agent: Agent,
        senses: Senses,
        stash: StashState,
        options: Options,
    ): BaseCompromise? {
        val home = stash.home ?: senses.serverHome ?: return null
        val self = agent.body.player
        val raider = agent.body.players().firstOrNull { other ->
            other !== self && other.isAlive && !other.isSpectator && !senses.isTeammate(other) &&
                home.closerToCenterThan(other.position(), options.stash.raidDetectRadius)
        }
        if (raider != null) return BaseCompromise(CompromiseReason.RAIDER_NEAR_BASE, raider.scoreboardName)
        if (!home.closerToCenterThan(self.position(), OBSERVE_RANGE)) return null
        val level = agent.body.level
        if (stash.isSealed) {
            val seal = stash.sealPos ?: home.above(2)
            if (level.isLoaded(seal) && level.getBlockState(seal).canBeReplaced()) {
                return BaseCompromise(CompromiseReason.SEAL_BROKEN, seal.toShortString())
            }
        }
        val chest = stash.chest
        if (chest != null && level.isLoaded(chest) && !level.getBlockState(chest).`is`(Blocks.CHEST)) {
            return BaseCompromise(CompromiseReason.CHEST_TAMPERED, chest.toShortString())
        }
        return null
    }

    /**
     * Pulls the highest-value stacks from [chest] into the player's inventory while space permits and [abort] stays
     * false; returns how many items were rescued.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun pullValuablesFromChest(
        agent: Agent,
        senses: Senses,
        chest: BlockPos,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var pulled = 0
        try {
            val ranked = menu.slots
                .filter { !it.isPlayerInventory && !it.item.isEmpty }
                .sortedByDescending { evacuationPriority(it.item, senses) }
            for (slot in ranked) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                if (!hasFreeSlot(agent)) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
                pulled += (before - after).coerceAtLeast(0)
            }
            waitTicks(2)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return pulled
    }

    /**
     * Executes emergency base evacuation: pulls valuables from an accessible stash chest, secures them in `/ec` when
     * out of combat, random-teleports away from the compromised coordinates, digs a new sealed underground vault and
     * overwrites `/sethome`.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun evacuate(
        agent: Agent,
        senses: Senses,
        stash: StashState,
        options: Options = Options(),
        hitOccurred: BooleanSupplier = BooleanSupplier { false },
    ): EvacuationOutcome {
        val abort = BooleanSupplier { hitOccurred.asBoolean || senses.isCombatTagged || !agent.body.player.isAlive }
        var saved = rescueChestLoot(agent, senses, stash, abort)
        if (!abort.asBoolean) {
            saved += Stash.stashValuables(agent, senses, chest = null, options = options, abort = abort)
        }
        if (senses.isCombatTagged || hitOccurred.asBoolean) return EvacuationOutcome.Deferred("combat tag")
        val tp = senses.commands.teleport
        val tpOutcome = Teleports.teleport(
            agent = agent,
            senses = senses,
            command = tp.randomTeleport,
            menuSteps = tp.randomTeleportMenu,
            options = options.teleport,
            hitOccurred = hitOccurred,
        )
        if (tpOutcome !is TeleportOutcome.Arrived) return EvacuationOutcome.Deferred("teleport")
        val newLanding = agent.body.player.blockPosition()
        val rebuilt = Stash.buildHiddenBase(agent, senses, newLanding, options, abort)
            ?: return EvacuationOutcome.Failed("no hidden site")
        if (!abort.asBoolean) {
            saved += Stash.stashValuables(agent, senses, rebuilt.chest, options, abort)
        }
        return EvacuationOutcome.Relocated(rebuilt.copy(stashedItems = saved), saved)
    }

    private suspend fun rescueChestLoot(
        agent: Agent,
        senses: Senses,
        stash: StashState,
        abort: BooleanSupplier,
    ): Int {
        val chest = stash.chest ?: return 0
        if (abort.asBoolean) return 0
        val player = agent.body.player
        if (!chest.closerToCenterThan(player.position(), CHEST_PULL_RANGE)) return 0
        if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return 0
        val raiderTooClose = agent.body.players().any { other ->
            other !== player && other.isAlive && !other.isSpectator && !senses.isTeammate(other) &&
                chest.closerToCenterThan(other.position(), CHEST_RAIDER_CLEARANCE)
        }
        if (raiderTooClose) return 0
        return pullValuablesFromChest(agent, senses, chest, abort)
    }

    private fun evacuationPriority(stack: ItemStack, senses: Senses): Int = when {
        senses.heartItem?.matches(stack) == true -> 10_000
        stack.`is`(Items.TOTEM_OF_UNDYING) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE) -> 6_000
        stack.`is`(Items.ENDER_CHEST) || stack.`is`(Items.END_CRYSTAL) || stack.`is`(Items.RESPAWN_ANCHOR) -> 4_500
        Stash.isValuable(stack, senses) -> 2_000 + stack.enchantments.size * 250 + stack.count
        else -> 100 + stack.count
    }

    private fun hasFreeSlot(agent: Agent): Boolean {
        val inventory = agent.body.player.inventory
        return (0 until Inventory.INVENTORY_SIZE).any { inventory.getItem(it).isEmpty }
    }
}
