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

import net.ccbluex.agent.world.Level
import java.util.concurrent.Executor

/**
 * Makes the library's copy of this level at once instead of in slices, so nothing depends on how fast that goes.
 *
 * @agent claude-opus-5-6
 */
internal fun Level.copyAtOnce() {
    if (!NativeLibrary.isAvailable) return
    (snapshot(0, 0, 0, 0, 0, 0) as? NativeSnapshot)?.registry
    val blocks = (this as? NativeLevel)?.liveBlocks ?: return
    blocks.sliceNanos = 1_000_000_000_000
    blocks.executor = Executor(Runnable::run)
}
