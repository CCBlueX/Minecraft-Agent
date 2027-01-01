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

package net.ccbluex.agent.natives

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.world.block.BlockState
import java.util.BitSet

/**
 * A copy of blocks that the native library can read too.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public interface NativeSnapshot {

    public val registry: NativeRegistry

    /**
     * How many block states there are, each with an id below it.
     */
    public val stateCount: Int

    public fun stateById(id: Int): BlockState

    /**
     * The ids of the states these blocks are in; some more do no harm.
     */
    public fun stateIds(): BitSet

    /**
     * These blocks for the native library; the caller closes them.
     */
    public fun toNative(): NativeRegion
}
