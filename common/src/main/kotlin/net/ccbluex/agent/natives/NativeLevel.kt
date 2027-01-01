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

/**
 * A level whose blocks the library can follow.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public interface NativeLevel {

    /**
     * The blocks around the players of this level, null where the library is not loaded. Call on the thread that ticks
     * the level.
     */
    public val liveBlocks: LiveBlocks?
}

/**
 * A player the library can move on from where it is.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public interface NativeMover {

    /**
     * Writes where the player is and how it moves to [player].
     */
    public fun copyTo(player: NativePlayer)

    /**
     * What moves the player now: attributes, effects and boots.
     */
    public fun nativeTraits(): NativeTraits
}
