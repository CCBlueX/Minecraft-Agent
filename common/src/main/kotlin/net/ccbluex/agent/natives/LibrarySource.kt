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

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.io.path.Path

/**
 * Where the library file comes from; null when this source has none for this machine.
 *
 * @agent claude-opus-5-6
 */
internal fun interface LibrarySource {
    fun find(): Path?
}

/**
 * The file the host names with `-Dnet.ccbluex.agent.native=<file>`.
 *
 * @agent claude-opus-5-6
 */
internal object NamedFile : LibrarySource {
    override fun find(): Path? = System.getProperty("net.ccbluex.agent.native")?.let(::Path)
}

/**
 * `natives/<system>-<architecture>/<file>` on the class path, copied out of a jar when it lies in one.
 *
 * @agent claude-opus-5-6
 */
internal object Bundled : LibrarySource {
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

    override fun find(): Path? {
        val name = System.mapLibraryName("minecraft_agent_ffi")
        val resource = Bundled::class.java.getResource("/natives/$system-$architecture/$name") ?: return null
        if (resource.protocol == "file") return Path.of(resource.toURI())
        val file = Files.createTempFile("minecraft-agent-", name)
        file.toFile().deleteOnExit()
        resource.openStream().use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
        return file
    }
}
