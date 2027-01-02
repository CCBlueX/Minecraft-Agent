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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import java.util.concurrent.ConcurrentHashMap
import java.util.function.BooleanSupplier

/**
 * A stasis chamber that holds a pearl of [teammate] above the trapdoor at [trapdoorPos].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StasisChamber @JvmOverloads constructor(
    public val teammate: String,
    public val trapdoorPos: BlockPos,
    public val dimensionId: String = Level.OVERWORLD,
)

/**
 * Brings a teammate home by closing the trapdoor of their stasis chamber once [call] asks for it. One bot answers a
 * call, and only within [callTimeoutMillis].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Stasis @JvmOverloads constructor(
    private val chambers: List<StasisChamber>,
    private val callTimeoutMillis: Long = 60_000,
) : Station {
    override val name: String = "Stasis"

    private val calls = ConcurrentHashMap<StasisChamber, Long>()

    /**
     * Asks for [teammate] to be brought home.
     */
    public fun call(teammate: String) {
        for (chamber in chambers) {
            if (chamber.teammate.equals(teammate, ignoreCase = true)) calls[chamber] = System.currentTimeMillis()
        }
    }

    override fun canUse(agent: Agent, center: BlockPos): Boolean = calledChamber(agent.body.level) != null

    /** @agent gemini-4-neon */
    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        val level = agent.body.level
        val chamber = calledChamber(level) ?: return 0
        val calledAt = if (abort.asBoolean) null else calls.remove(chamber)
        if (calledAt == null) return 0
        var closed = false
        try {
            val pos = chamber.trapdoorPos
            fun isOpen() = level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN) == true
            if (!isOpen()) agent.useBlock(pos) { isOpen() || abort.asBoolean }
            if (!isOpen()) return 0
            waitTicks(2)
            agent.useBlock(pos) { !isOpen() || abort.asBoolean }
            waitTicks(2)
            closed = !isOpen()
            return if (closed) 1 else 0
        } finally {
            if (!closed) calls.merge(chamber, calledAt, ::maxOf)
        }
    }

    private fun calledChamber(level: Level): StasisChamber? {
        val oldest = System.currentTimeMillis() - callTimeoutMillis
        calls.values.removeIf { it < oldest }
        return calls.keys.firstOrNull { chamber ->
            chamber.dimensionId == level.dimension() && isStasisTrapdoor(level.getBlockState(chamber.trapdoorPos))
        }
    }

    internal companion object {
        internal fun isStasisTrapdoor(state: BlockState): Boolean =
            state.`is`(BlockKind.TRAPDOOR) && state.`is`(BlockKind.OPENS_BY_HAND)
    }
}
