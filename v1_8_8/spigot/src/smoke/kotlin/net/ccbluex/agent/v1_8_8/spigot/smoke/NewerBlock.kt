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

package net.ccbluex.agent.v1_8_8.spigot.smoke

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.v1_8_8.spigot.nativeRegistry
import net.ccbluex.agent.v1_8_8.spigot.putChunk
import net.ccbluex.agent.v1_8_8.spigot.toNative
import org.bukkit.World
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld

private const val ID = 200

/**
 * Puts a block only newer versions have at [x] [y] [z], as maps saved by them hold it; the state the native library
 * then has there, or null without the library.
 *
 * @agent claude-opus-5-6
 */
@OptIn(InternalAgentApi::class)
internal fun putNewerBlock(world: World, x: Int, y: Int, z: Int): Result<Int?>? {
    val handle = (world as CraftWorld).handle
    val chunk = handle.getChunkAt(x shr 4, z shr 4)
    chunk.sections[y shr 4].idArray[(y and 15 shl 8) or (z and 15 shl 4) or (x and 15)] = Char(ID shl 4)
    if (!NativeLibrary.isAvailable) return null
    return runCatching {
        handle.toNative(nativeRegistry()).use {
            it.putChunk(chunk)
            it.getBlock(x, y, z)
        }
    }
}
