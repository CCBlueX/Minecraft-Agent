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

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipInputStream

/**
 * @agent claude-opus-5-6
 */
internal fun interface LibrarySource {
    fun read(file: LibraryFile): ByteArray?
}

/**
 * @agent claude-opus-5-6
 */
internal object Bundled : LibrarySource {
    override fun read(file: LibraryFile): ByteArray? =
        Bundled::class.java.getResourceAsStream("/${file.path}")?.use { it.readNBytes(file.size + 1) }
}

/**
 * @agent claude-opus-5-6
 */
internal class Download(private val release: LibraryRelease, private val listener: LibraryListener) : LibrarySource {

    override fun read(file: LibraryFile): ByteArray {
        val folder = "${release.repository}/net/ccbluex/minecraft-agent-natives/${release.version}"
        val url = "$folder/minecraft-agent-natives-${release.version}-${file.target}.jar"
        try {
            val connection = URI(url).toURL().openConnection()
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            return connection.getInputStream().use { input ->
                val jar = ZipInputStream(Counted(input, connection.contentLengthLong).buffered())
                if (generateSequence(jar::getNextEntry).none { it.name == file.path }) {
                    throw IOException("it has no ${file.path}")
                }
                jar.readNBytes(file.size + 1)
            }
        } catch (e: IOException) {
            throw IOException("Cannot download $url: $e", e)
        }
    }

    private inner class Counted(input: InputStream, private val size: Long) : FilterInputStream(input) {
        private var bytes = 0L

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) {
                bytes += count
                listener.downloading(bytes, size)
            }
            return count
        }
    }
}
