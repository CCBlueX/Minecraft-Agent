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

package net.ccbluex.agent.navigation.walk

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.world.block.BlockState

/**
 * Tracks unconfirmed block breaks, placements and uses, and expires or judges them against server answers.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class BlockVerdicts(private val context: NavigationContext) {

    private val body get() = context.body
    private val level get() = body.level

    var digging: BlockPos? = null
    var lastDigging: BlockPos? = null

    private val dug = HashMap<BlockPos, Int>()
    private val restored = HashMap<BlockPos, Int>()
    val unbreakable = LongOpenHashSet()

    private val unconfirmed = HashMap<BlockPos, PlacedBlock>()
    private val unconfirmedOpens = HashMap<BlockPos, Int>()

    var placement: PlacedBlock? = null
        private set

    var rejectedInRow = 0
        private set

    var rejections = 0
        private set

    fun isUnconfirmed(pos: BlockPos) = pos in unconfirmed

    fun isDugUnconfirmed(pos: BlockPos) = pos in dug || digging == pos

    /**
     * Whether the block at [pos] is gone here, but maybe not for the server.
     *
     * @agent claude-opus-5-6
     */
    fun isDug(pos: BlockPos) = pos in dug

    fun isOpenUnconfirmed(pos: BlockPos) = pos in unconfirmedOpens

    fun forgetRejections() {
        rejectedInRow = 0
    }

    fun stopDigging() {
        if (digging != null) {
            digging = null
            body.stopDestroy()
        }
    }

    fun recordDug(pos: BlockPos, tick: Int) {
        dug.putIfAbsent(pos, tick)
    }

    fun recordOpened(pos: BlockPos, tick: Int) {
        unconfirmedOpens[pos] = tick
    }

    fun recordPlaced(pos: BlockPos, tick: Int) {
        val placed = PlacedBlock(pos, tick)
        unconfirmed[placed.pos] = placed
        placement = placed
        context.listener.blockPlaced(placed)
    }

    fun answer(pos: BlockPos, state: BlockState): Boolean {
        unconfirmed.remove(pos)?.let { judge(it, kept = !state.canBeReplaced()) }
        unconfirmedOpens.remove(pos)
        if (digging == pos) digging = null
        if (dug.remove(pos) == null || state.getCollisionShape(level, pos).isEmpty) {
            return false
        }
        val times = (restored[pos] ?: 0) + 1
        restored[pos] = times
        context.logger.warn("The server put back the block broken at {} ({} times)", pos, times)
        if (times < 2) {
            return false
        }
        unbreakable.add(pos.asLong())
        return true
    }

    fun breakRefused(): BlockPos? {
        val pos = lastDigging ?: return null
        lastDigging = null
        if (digging == pos) {
            digging = null
            body.stopDestroy()
        }
        dug.remove(pos)
        unbreakable.add(pos.asLong())
        context.logger.warn("The server refused to break the block at {}", pos)
        return pos
    }

    fun expire(ticks: Int) {
        if (unconfirmed.isEmpty() && unconfirmedOpens.isEmpty() && dug.isEmpty()) {
            return
        }

        val timeout = verdictTicks()
        unconfirmedOpens.values.removeIf { ticks - it > timeout }
        dug.entries.removeIf { (pos, tick) ->
            val isExpired = ticks - tick > timeout
            if (isExpired && digging == pos) digging = null
            isExpired
        }
        val iterator = unconfirmed.values.iterator()
        while (iterator.hasNext()) {
            val placed = iterator.next()
            if (ticks - placed.tick > timeout) {
                iterator.remove()
                judge(placed, kept = !level.getBlockState(placed.pos).canBeReplaced())
            }
        }
    }

    private fun judge(placed: PlacedBlock, kept: Boolean) {
        placed.verdict = if (kept) PlacedBlock.Verdict.KEPT else PlacedBlock.Verdict.REJECTED
        rejectedInRow = if (kept) 0 else rejectedInRow + 1
        if (kept) {
            context.listener.blockKept(placed)
        } else {
            rejections++
            context.logger.warn("The server took back the block placed at {}", placed.pos)
            context.listener.blockRejected(placed)
        }
    }

    private fun verdictTicks() = VERDICT_TICKS + body.latencyMillis / MILLIS_PER_TICK * 2

    fun clear() {
        digging = null
        lastDigging = null
        unconfirmed.clear()
        unconfirmedOpens.clear()
        dug.clear()
        restored.clear()
        unbreakable.clear()
        placement = null
        rejectedInRow = 0
    }

    private companion object {
        const val VERDICT_TICKS = 10
        const val MILLIS_PER_TICK = 50
    }
}
