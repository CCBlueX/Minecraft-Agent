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

package net.ccbluex.agent.build

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.security.MessageDigest
import java.util.HexFormat

/**
 * @agent claude-opus-5-6
 */
abstract class LibraryList : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val libraries: ConfigurableFileCollection

    @get:Input
    abstract val files: MapProperty<String, String>

    @get:Input
    abstract val release: Property<String>

    @get:Input
    abstract val repository: Property<String>

    @get:Input
    abstract val canDownload: Property<Boolean>

    @get:OutputFile
    abstract val list: RegularFileProperty

    @TaskAction
    fun write() {
        val lines = files.get().toSortedMap().flatMap { (target, name) ->
            val library = libraries.map { it.resolve("$target/$name") }.find { it.isFile } ?: return@flatMap emptyList()
            val hash = MessageDigest.getInstance("SHA-256").digest(library.readBytes())
            listOf(
                "$target.file=$name",
                "$target.sha256=${HexFormat.of().formatHex(hash)}",
                "$target.size=${library.length()}",
            )
        }
        val header = listOf(
            "version=${release.get()}", "repository=${repository.get()}", "download=${canDownload.get()}",
        )
        list.get().asFile.writeText((header + lines).joinToString("\n", postfix = "\n"))
    }
}
