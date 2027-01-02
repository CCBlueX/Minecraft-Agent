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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.BiConsumer
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class SnapshotFileTest {
    private data class Note(val text: String, val item: Item = Items.DIAMOND, val pos: BlockPos = BlockPos(1, -2, 3))

    @TempDir
    lateinit var folder: File

    private val notes by lazy { SnapshotFile(Note::class.java, File(folder, "saves/note.json")) }

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    private fun save(text: String) {
        notes.save(Note(text))
        notes.flush()
    }

    private fun load(): Note? = notes.load().get(10, TimeUnit.SECONDS)

    private fun cutOff(file: File) = file.writeText(file.readText().dropLast(12))

    @Test
    fun `loads what it saved`() {
        assertNull(load())
        save("first")
        assertEquals(Note("first"), load())
        save("second")
        assertEquals(Note("second"), load())
        assertEquals(listOf("note.json", "note.json.bak"), notes.file.parentFile.list()?.sorted())
    }

    @Test
    fun `falls back to the backup when the file is cut off`() {
        save("first")
        save("second")
        cutOff(notes.file)
        assertEquals(Note("first"), load())
        save("third")
        assertEquals(Note("third"), load())
        cutOff(notes.file)
        assertEquals(Note("first"), load())
    }

    @Test
    fun `loads nothing when file and backup are cut off`() {
        save("first")
        save("second")
        cutOff(notes.file)
        cutOff(notes.backup)
        assertNull(load())
    }

    @Test
    fun `tells about a save that failed`() {
        val failed = CompletableFuture<File>()
        val target = File(blockedFolder(), "note.json")
        SnapshotFile(Note::class.java, target) { file, _ -> failed.complete(file) }.save(Note("lost"))
        assertEquals(target, failed.get(10, TimeUnit.SECONDS))
    }

    @Test
    fun `leaves the disk to its own thread and writes only the last of several quick saves`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = BiConsumer<File, Exception> { _, _ ->
            started.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        SnapshotFile(Note::class.java, File(blockedFolder(), "note.json"), slow).save(Note("lost"))
        assertTrue(started.await(10, TimeUnit.SECONDS))

        for (text in listOf("first", "second", "last")) notes.save(Note(text))
        val loaded = notes.load()
        assertFalse(notes.file.parentFile.exists())
        assertFalse(loaded.isDone)

        release.countDown()
        assertEquals(Note("last"), loaded.get(10, TimeUnit.SECONDS))
        assertFalse(notes.backup.exists())
    }

    private fun blockedFolder() = File(folder, "blocked").apply { writeText("") }
}
