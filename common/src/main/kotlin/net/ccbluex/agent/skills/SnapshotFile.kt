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

package net.ccbluex.agent.skills

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.item.Item
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.BiConsumer

/**
 * Keeps the latest [T] in a JSON [file] and the one before it in [backup], which [load] falls back to when the file is
 * cut off. All file access happens on a thread of its own; [onFailure] hears there about a save that did not work.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class SnapshotFile<T : Any> @JvmOverloads constructor(
    private val type: Class<T>,
    public val file: File,
    private val onFailure: BiConsumer<File, Exception> = LOG_FAILURE,
) {
    public val backup: File = File(file.absoluteFile.parentFile, "${file.name}.bak")

    private val pending = AtomicReference<T?>()

    /**
     * Writes [value] soon. Of several values waiting for a slow disk only the last is written.
     */
    public fun save(value: T) {
        if (pending.getAndSet(value) == null) THREAD.execute(::writePending)
    }

    /**
     * Reads the newest value there is, after every save before this call; null when nothing readable was saved.
     */
    public fun load(): CompletableFuture<T?> = CompletableFuture.supplyAsync({ read(file) ?: read(backup) }, THREAD)

    /**
     * Waits for the saves before this call, for the host's shutdown and for tests.
     */
    public fun flush() {
        CompletableFuture.runAsync({ }, THREAD).get(FLUSH_SECONDS, TimeUnit.SECONDS)
    }

    private fun writePending() {
        val value = pending.getAndSet(null) ?: return
        try {
            val target = file.absoluteFile.toPath()
            Files.createDirectories(target.parent)
            val written = target.resolveSibling("${file.name}.tmp")
            Files.write(written, GSON.toJson(value).toByteArray())
            if (read(file) != null) Files.move(target, backup.toPath(), REPLACE_EXISTING)
            Files.move(written, target, REPLACE_EXISTING)
        } catch (failure: Exception) {
            onFailure.accept(file, failure)
        }
    }

    private fun read(from: File): T? = runCatching { GSON.fromJson(from.readText(), type) }.getOrNull()

    private companion object {
        const val FLUSH_SECONDS = 10L

        val LOG_FAILURE = BiConsumer<File, Exception> { file, failure ->
            LoggerFactory.getLogger("Agent/SnapshotFile").error("Could not save {}", file, failure)
        }

        val THREAD = Executors.newSingleThreadExecutor { Thread(it, "Agent snapshots").apply { isDaemon = true } }

        val GSON: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping()
            .text(Item::class.java, Item::id, Item::of)
            .text(BlockPos::class.java, { "${it.x} ${it.y} ${it.z}" }) { text ->
                val (x, y, z) = text.split(' ').map(String::toInt)
                BlockPos(x, y, z)
            }
            .create()

        fun <V> GsonBuilder.text(type: Class<V>, write: (V) -> String, read: (String) -> V): GsonBuilder =
            registerTypeHierarchyAdapter(type, JsonSerializer<V> { value, _, _ -> JsonPrimitive(write(value)) })
                .registerTypeHierarchyAdapter(type, JsonDeserializer { json, _, _ -> read(json.asString) })
    }
}
