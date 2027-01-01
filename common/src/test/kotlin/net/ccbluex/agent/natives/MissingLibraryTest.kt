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

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.net.URLClassLoader
import kotlin.test.assertEquals

/**
 * Loads the searches where no native library is on the class path, as on a system it is not built for: the Kotlin
 * ones run there, so nothing may fail before they do.
 *
 * @agent claude-opus-5-6
 */
class MissingLibraryTest {

    @ParameterizedTest
    @ValueSource(classes = [NativeFlight::class, NativeSearch::class, NativePassage::class])
    fun `loads without the library`(type: Class<*>) {
        val entries = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
        val urls = entries.filter { !File(it, "natives").isDirectory }.map { it.toURI().toURL() }
        URLClassLoader(urls.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
            val library = Class.forName(NativeLibrary::class.java.name, true, loader)
            val instance = library.getField("INSTANCE").get(null)
            assertEquals(false, library.getMethod("isAvailable").invoke(instance))
            Class.forName(type.name, true, loader)
        }
    }
}
