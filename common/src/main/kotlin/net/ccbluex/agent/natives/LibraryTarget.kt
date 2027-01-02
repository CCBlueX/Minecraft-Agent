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

import java.util.Locale
import kotlin.io.path.Path
import kotlin.io.path.isReadable
import kotlin.io.path.useLines

/**
 * @agent claude-opus-5-6
 */
internal object LibraryTarget {

    private val system = System.getProperty("os.name").lowercase(Locale.ROOT).let { name ->
        when {
            name.startsWith("windows") -> "windows"
            name.startsWith("mac") -> "macos"
            else -> name
        }
    }
    private val architecture = when (val name = System.getProperty("os.arch")) {
        "amd64", "x86_64" -> "x64"
        "aarch64" -> "arm64"
        else -> name
    }
    private val isMusl = Path("/proc/self/maps").let { maps ->
        maps.isReadable() && maps.useLines { lines -> lines.any { "/ld-musl-" in it } }
    }

    val current: String = "$system-$architecture" + if (isMusl) "-musl" else ""
}
