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

import java.net.URI
import java.util.Properties

/**
 * @agent claude-opus-5-6
 */
internal class LibraryRelease(private val properties: Properties) {

    val version: String = properties.getProperty("version").orEmpty()
    val repository: URI = URI(properties.getProperty("repository").orEmpty())
    val canDownload: Boolean = properties.getProperty("download").toBoolean()

    fun file(target: String): LibraryFile? = properties.getProperty("$target.file")?.let { name ->
        LibraryFile(
            target,
            name,
            properties.getProperty("$target.sha256"),
            properties.getProperty("$target.size").toInt(),
        )
    }

    companion object {
        val CURRENT: LibraryRelease by lazy {
            val properties = Properties()
            LibraryRelease::class.java.getResourceAsStream("natives.properties")?.use(properties::load)
            LibraryRelease(properties)
        }
    }
}
