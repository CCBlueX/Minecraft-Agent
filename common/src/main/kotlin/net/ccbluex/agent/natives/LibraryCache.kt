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

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeBytes

/**
 * @agent claude-opus-5-6
 */
internal class LibraryCache(private val directory: Path) {

    fun find(file: LibraryFile, sources: List<LibrarySource>): Path? {
        val cached = directory.resolve(file.sha256.take(16)).resolve(file.name)
        if (file.matches(cached)) return cached
        val bytes = sources.firstNotNullOfOrNull { it.read(file) } ?: return null
        if (!file.matches(bytes)) {
            throw IOException(
                "${file.path} has the wrong SHA-256: it is damaged, or the Minecraft Agent modules differ in version",
            )
        }
        try {
            write(bytes, file, cached)
        } catch (e: IOException) {
            throw IOException("Cannot write the native library to $cached: $e", e)
        }
        return cached
    }

    private fun write(bytes: ByteArray, file: LibraryFile, cached: Path) {
        cached.parent.createDirectories()
        val temporary = createTempFile(cached.parent, file.name, ".tmp")
        try {
            temporary.writeBytes(bytes)
            Files.move(temporary, cached, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            if (!file.matches(cached)) throw e
        } finally {
            temporary.deleteIfExists()
        }
    }

    @OptIn(ExperimentalPathApi::class)
    fun removeOld(used: Path) {
        val month = Instant.now().minus(30, ChronoUnit.DAYS)
        directory.listDirectoryEntries()
            .filter { it != used.parent && HASH.matches(it.name) && it.getLastModifiedTime().toInstant() < month }
            .forEach { it.deleteRecursively() }
    }

    private companion object {
        val HASH = Regex("[0-9a-f]{16}")
    }
}
