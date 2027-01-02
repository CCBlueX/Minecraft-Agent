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

import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.fileSize
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes

/**
 * @agent claude-opus-5-6
 */
internal class LibraryFile(val target: String, val name: String, val sha256: String, val size: Int) {

    val path: String = "natives/$target/$name"

    fun matches(bytes: ByteArray): Boolean = bytes.size == size &&
        MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(bytes), HexFormat.of().parseHex(sha256))

    fun matches(file: Path): Boolean =
        file.isRegularFile() && file.fileSize() == size.toLong() && matches(file.readBytes())
}
