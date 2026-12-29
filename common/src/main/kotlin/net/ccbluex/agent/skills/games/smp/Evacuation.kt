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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.depositToMenu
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
     * Evacuated valuables, relocated to [newStash], saved [itemsSaved] loose items and rescued or packed
     * [shulkersSaved] shulker boxes along the way.
     *
     * @agent gemini-4-neon
     */
    public data class Relocated @JvmOverloads constructor(
        public val newStash: StashState,
        public val itemsSaved: Int,
        public val shulkersSaved: Int = 0,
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
        if (stash.home != null && stash.dimensionId != agent.body.level.dimension()) return null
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
        onlyShulkers: Boolean = false,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var pulled = 0
        try {
            val ranked = menu.slots
                .filter {
                    !it.isPlayerInventory && !it.item.isEmpty &&
                        (!onlyShulkers || ShulkerPacker.isShulkerBox(it.item))
                }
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
     * Executes emergency base evacuation: discovers all accessible vault chests, pulls filled shulker boxes first,
     * packs loose high-value stacks into any carried empty shulker boxes to multiply `/ec` capacity, secures valuables
     * into `/ec` when out of combat, random-teleports away from compromised coordinates, digs a new sealed vault and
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
        val (savedFromVault, shulkersSaved) = rescueVaultMultiWave(agent, senses, stash, options, abort)
        var saved = savedFromVault
        if (senses.isCombatTagged || hitOccurred.asBoolean) return EvacuationOutcome.Deferred("combat tag")
        val rtp = PortalSafety.dimensionRtpPlan(senses, agent.body.level.dimension())
        val tpOutcome = Teleports.teleport(
            agent = agent,
            senses = senses,
            command = rtp?.command,
            menuSteps = rtp?.menuSteps.orEmpty(),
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
        return EvacuationOutcome.Relocated(rebuilt.copy(stashedItems = saved), saved, shulkersSaved)
    }

    private suspend fun rescueVaultMultiWave(
        agent: Agent,
        senses: Senses,
        stash: StashState,
        options: Options,
        abort: BooleanSupplier,
    ): Pair<Int, Int> {
        val chests = if (options.stash.packShulkers) {
            ShulkerPacker.discoverVaultChests(agent, stash)
        } else {
            listOfNotNull(stash.chest)
        }
        var (totalSaved, shulkersSecured) = if (options.stash.packShulkers && !abort.asBoolean) {
            pullShulkersFirst(agent, senses, chests, options, abort)
        } else {
            0 to 0
        }
        for (wave in 0 until MAX_RESCUE_WAVES) {
            if (abort.asBoolean) break
            val (waveSaved, waveShulkers, pulled) = runRescueWave(agent, senses, chests, options, abort)
            totalSaved += waveSaved
            shulkersSecured += waveShulkers
            if (pulled == 0 || waveSaved == 0) break
        }
        return totalSaved to shulkersSecured
    }

    private suspend fun pullShulkersFirst(
        agent: Agent,
        senses: Senses,
        chests: List<BlockPos>,
        options: Options,
        abort: BooleanSupplier,
    ): Pair<Int, Int> {
        pullFromAccessibleChests(agent, senses, chests, abort, onlyShulkers = true)
        val filledBefore = countCarriedFilledShulkers(agent)
        if (filledBefore == 0 || abort.asBoolean) return 0 to 0
        val moved = depositFilledShulkersOnly(agent, senses, options, abort)
        val secured = (filledBefore - countCarriedFilledShulkers(agent)).coerceAtLeast(0)
        return moved to secured
    }

    private suspend fun runRescueWave(
        agent: Agent,
        senses: Senses,
        chests: List<BlockPos>,
        options: Options,
        abort: BooleanSupplier,
    ): Triple<Int, Int, Int> {
        val pulled = pullFromAccessibleChests(agent, senses, chests, abort, onlyShulkers = false)
        var shulkers = 0
        if (!abort.asBoolean && options.stash.packShulkers) {
            val packed = ShulkerPacker.packCarriedValuables(agent, senses, abort) { evacuationPriority(it, senses) }
            if (packed > 0) shulkers++
        }
        val filledBefore = countCarriedFilledShulkers(agent)
        val stashed = if (!abort.asBoolean) {
            Stash.stashValuables(agent, senses, chest = null, options = options, abort = abort)
        } else {
            0
        }
        shulkers += (filledBefore - countCarriedFilledShulkers(agent)).coerceAtLeast(0)
        return Triple(stashed, shulkers, pulled)
    }

    private suspend fun pullFromAccessibleChests(
        agent: Agent,
        senses: Senses,
        chests: List<BlockPos>,
        abort: BooleanSupplier,
        onlyShulkers: Boolean,
    ): Int {
        var pulled = 0
        for (chest in chests) {
            if (abort.asBoolean || !hasFreeSlot(agent)) break
            if (canSafelyReachChest(agent, senses, chest)) {
                pulled += pullValuablesFromChest(agent, senses, chest, abort, onlyShulkers = onlyShulkers)
            }
        }
        return pulled
    }

    private suspend fun depositFilledShulkersOnly(
        agent: Agent,
        senses: Senses,
        options: Options,
        abort: BooleanSupplier,
    ): Int {
        val ecCommand = senses.commands.utility.enderChest ?: return 0
        val outcome = agent.depositToMenu(
            openCommand = { senses.sendCommand(ecCommand) },
            items = ItemMatch(ShulkerPacker::isFilledShulkerBox),
            spec = options.stash.enderChestMenu,
            abort = BooleanSupplier { abort.asBoolean || senses.isCombatTagged },
        )
        return (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
    }

    private fun canSafelyReachChest(agent: Agent, senses: Senses, chest: BlockPos): Boolean {
        val player = agent.body.player
        if (!chest.closerToCenterThan(player.position(), CHEST_PULL_RANGE)) return false
        if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return false
        return agent.body.players().none { other ->
            other !== player && other.isAlive && !other.isSpectator && !senses.isTeammate(other) &&
                chest.closerToCenterThan(other.position(), CHEST_RAIDER_CLEARANCE)
        }
    }

    private fun countCarriedFilledShulkers(agent: Agent): Int {
        val inv = agent.body.player.inventory
        return (0 until Inventory.INVENTORY_SIZE).count { ShulkerPacker.isFilledShulkerBox(inv.getItem(it)) }
    }

    /**
     * Scores [stack] for evacuation pull order: filled shulker boxes rank strictly above single loose stacks,
     * followed by hearts, empty shulker boxes, totems, enchanted golden apples and other valuables.
     */
    @JvmStatic
    public fun evacuationPriority(stack: ItemStack, senses: Senses): Int = when {
        ShulkerPacker.isFilledShulkerBox(stack) ->
            20_000 + stack.containerItems.sumOf { looseItemPriority(it, senses) }
        senses.heartItem?.matches(stack) == true -> 10_000
        ShulkerPacker.isEmptyShulkerBox(stack) -> 8_000
        else -> looseItemPriority(stack, senses)
    }

    private fun looseItemPriority(stack: ItemStack, senses: Senses): Int = when {
        senses.heartItem?.matches(stack) == true -> 10_000
        stack.`is`(Items.TOTEM_OF_UNDYING) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE) -> 6_000
        stack.`is`(Items.ENDER_CHEST) || stack.`is`(Items.END_CRYSTAL) || stack.`is`(Items.RESPAWN_ANCHOR) -> 4_500
        Stash.isValuable(stack, senses) -> 2_000 + stack.enchantments.size * 250 + stack.count
        else -> 100 + stack.count
    }

    private const val MAX_RESCUE_WAVES = 4

    private fun hasFreeSlot(agent: Agent): Boolean {
        val inventory = agent.body.player.inventory
        return (0 until Inventory.INVENTORY_SIZE).any { inventory.getItem(it).isEmpty }
    }
}
