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
import net.ccbluex.agent.tick.waitTicks
import java.util.function.BiPredicate
import java.util.function.BooleanSupplier

/**
 * Work at one kind of block, such as an anvil, with what the bot carries.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public interface Station {
    public val name: String

    /**
     * Whether there is something to do and the block for it, carried or near [center].
     */
    public fun canUse(agent: Agent, center: BlockPos): Boolean

    /**
     * Does one round of work and returns how much came out of it, 0 when nothing did or [abort] said to stop.
     */
    public suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int

    public companion object {
        /**
         * A station for callers without coroutines: [tick] runs every tick until it returns true.
         */
        @JvmStatic
        public fun ticking(
            name: String,
            canUse: BiPredicate<Agent, BlockPos>,
            tick: BiPredicate<Agent, BlockPos>,
        ): Station = object : Station {
            override val name = name

            override fun canUse(agent: Agent, center: BlockPos) = canUse.test(agent, center)

            override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
                while (!abort.asBoolean) {
                    if (tick.test(agent, center)) return 1
                    waitTicks(1)
                }
                return 0
            }
        }
    }
}
