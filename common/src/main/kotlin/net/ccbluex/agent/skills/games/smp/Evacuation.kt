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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Saves the best of the base to the ender chest, leaves and builds a new base far away.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.evacuate(): Int {
    val abort = BooleanSupplier { isHit || senses.isCombatTagged || !agent.body.player.isAlive }
    rescueStash(abort)
    val exit = randomTeleport(bases.dimension)
    if (abort.asBoolean || !canTeleport(exit?.command) || !teleport(exit?.command, exit?.menu.orEmpty())) {
        waitTicks(10)
        return 0
    }
    val rebuilt = buildHiddenBase(agent.body.player.blockPosition(), abort)
    bases.moved(rebuilt)
    if (rebuilt == null) return 0
    if (!abort.asBoolean) stashValuables(rebuilt.chest, abort)
    return 1
}

private suspend fun Session.rescueStash(abort: BooleanSupplier) {
    val chests = if (options.stash.packShulkers) vaultChests(stash) else listOfNotNull(stash.chest)
    repeat(4) {
        var pulled = 0
        for (chest in chests) {
            if (abort.asBoolean || !canReachChest(chest)) continue
            pulled += agent.atContainer(chest, abort) { agent.withdrawStacks(it, abort, priority = ::rescuePriority) }
        }
        if (abort.asBoolean) return
        val packed = if (options.stash.packShulkers) packValuables(abort, ::rescuePriority) else 0
        val shulkers = countFilledShulkers()
        val stashed = stashValuables(chest = null, abort)
        record(Stat.SHULKERS_SAVED, shulkers - countFilledShulkers())
        record(Stat.SHULKER_ITEMS_PACKED, packed)
        if (pulled == 0 || stashed == 0) return
    }
}

private fun Session.countFilledShulkers() = agent.body.player.inventory.stacks.count { it.isFilledShulkerBox }

private fun Session.canReachChest(chest: BlockPos): Boolean =
    chest.closerToCenterThan(agent.body.player.position(), 24.0) &&
        agent.body.level.getBlockState(chest).`is`(Blocks.CHEST) &&
        strangersNear(chest, 6.0).isEmpty()

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.rescuePriority(stack: ItemStack): Int = when {
    stack.isFilledShulkerBox -> 20_000 + stack.containerItems.sumOf(::rescuePriority)
    isHeart(stack) -> 10_000
    stack.isShulkerBox -> 8_000
    stack.`is`(Items.TOTEM_OF_UNDYING) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE) -> 6_000
    stack.`is`(Items.ENDER_CHEST) || stack.`is`(Items.END_CRYSTAL) || stack.`is`(Items.RESPAWN_ANCHOR) -> 4_500
    isValuable(stack) -> 2_000 + stack.enchantments.size * 250 + stack.count
    else -> 100 + stack.count
}
