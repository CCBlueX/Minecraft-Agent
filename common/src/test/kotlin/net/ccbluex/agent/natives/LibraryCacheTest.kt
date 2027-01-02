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

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class LibraryCacheTest {

    @TempDir
    private lateinit var directory: Path

    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
    private val library = Random(1).nextBytes(400_000)
    private val file = LibraryFile("linux-x64", "library.so", sha256(library), library.size)
    private val cached get() = directory.resolve(file.sha256.take(16)).resolve(file.name)
    private val progress = mutableListOf<Pair<Long, Long>>()

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    @Test
    fun `downloads once and reads the cache after`() {
        val jar = jar(file.path, library)
        val download = serve { it.answer(jar, jar.size) }
        assertEquals(cached, LibraryCache(directory).find(file, listOf(download)))
        assertContentEquals(library, cached.readBytes())
        assertEquals(jar.size.toLong(), progress.last().second)
        assertTrue(progress.zipWithNext().all { (before, after) -> before.first < after.first })
        assertEquals(cached, LibraryCache(directory).find(file, listOf(LibrarySource { error("read twice") })))
    }

    @Test
    fun `keeps nothing of a wrong library`() {
        val wrong = jar(file.path, library.copyOf().also { it[5]++ })
        val failure = assertFailsWith<IOException> {
            LibraryCache(directory).find(file, listOf(serve { it.answer(wrong, wrong.size) }))
        }
        assertContains(failure.message.orEmpty(), "wrong SHA-256")
        assertEquals(emptyList(), directory.listDirectoryEntries())
    }

    @Test
    fun `keeps nothing of a broken connection`() {
        val jar = jar(file.path, library)
        val failure = assertFailsWith<IOException> {
            LibraryCache(directory).find(file, listOf(serve { it.answer(jar.copyOf(jar.size / 2), jar.size) }))
        }
        assertContains(failure.message.orEmpty(), "Cannot download http://localhost")
        assertEquals(emptyList(), directory.listDirectoryEntries())
    }

    @Test
    fun `names the address nobody serves`() {
        val missing = serve { it.sendResponseHeaders(404, -1) }
        assertFailsWith<IOException> { LibraryCache(directory).find(file, listOf(missing)) }
        server.stop(0)
        val failure = assertFailsWith<IOException> { LibraryCache(directory).find(file, listOf(missing)) }
        assertContains(failure.message.orEmpty(), "minecraft-agent-natives-1.3.0-linux-x64.jar")
    }

    @Test
    fun `replaces a damaged file`() {
        cached.parent.createDirectories()
        cached.writeBytes(library.copyOf().also { it[0]++ })
        assertEquals(cached, LibraryCache(directory).find(file, listOf(LibrarySource { library })))
        assertContentEquals(library, cached.readBytes())
    }

    @Test
    fun `finds nothing without a source`() {
        assertNull(LibraryCache(directory).find(file, listOf(LibrarySource { null })))
    }

    @Test
    fun `names the folder it cannot write`() {
        val blocked = directory.resolve("blocked")
        blocked.writeText("")
        val failure = assertFailsWith<IOException> {
            LibraryCache(blocked).find(file, listOf(LibrarySource { library }))
        }
        assertContains(failure.message.orEmpty(), blocked.toString())
    }

    @Test
    fun `is written by many at once`() {
        Executors.newFixedThreadPool(16).use { pool ->
            val finds = List(64) { Callable { LibraryCache(directory).find(file, listOf(LibrarySource { library })) } }
            pool.invokeAll(finds).forEach { assertEquals(cached, it.get()) }
        }
        assertEquals(listOf(cached), cached.parent.listDirectoryEntries())
    }

    @Test
    fun `removes libraries of old versions only`() {
        val old = directory.resolve("0123456789abcdef").createDirectories()
        val foreign = directory.resolve("world").createDirectories()
        val recent = directory.resolve("fedcba9876543210").createDirectories()
        for (folder in listOf(old, foreign)) {
            folder.resolve("file").writeText("")
            folder.setLastModifiedTime(FileTime.from(Instant.now().minusSeconds(40 * 86_400)))
        }
        LibraryCache(directory).removeOld(cached)
        assertFalse(old.exists())
        assertTrue(foreign.exists() && recent.exists())
    }

    private fun serve(answer: (HttpExchange) -> Unit): LibrarySource {
        server.createContext("/net/ccbluex/minecraft-agent-natives/1.3.0/minecraft-agent-natives-1.3.0-linux-x64.jar") {
            it.use(answer)
        }
        server.start()
        val properties = Properties()
        properties["version"] = "1.3.0"
        properties["repository"] = "http://localhost:${server.address.port}"
        return Download(LibraryRelease(properties), object : LibraryListener {
            override fun downloading(bytes: Long, size: Long) {
                progress += bytes to size
            }
        })
    }

    private fun HttpExchange.answer(body: ByteArray, length: Int) {
        sendResponseHeaders(200, length.toLong())
        responseBody.write(body)
        responseBody.flush()
    }

    private fun jar(name: String, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { jar ->
            jar.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
            jar.putNextEntry(ZipEntry(name))
            jar.write(content)
        }
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
}
