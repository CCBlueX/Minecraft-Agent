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

import it.unimi.dsi.fastutil.longs.LongSets
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.function.Predicate
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Searches while the library still loads in the background, or is missing for good, leave the route to Kotlin; the
 * first one after that runs natively.
 *
 * @agent claude-opus-5-6
 */
class LateLibraryTest {

    @ParameterizedTest
    @ValueSource(classes = [Searches::class, Flights::class])
    fun `searches natively once the library is there`(type: Class<*>, @TempDir directory: Path) {
        val entries = System.getProperty("java.class.path").split(File.pathSeparator)
        val urls = entries.map { File(it).toURI().toURL() }
        URLClassLoader(urls.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { fresh ->
            @Suppress("UNCHECKED_CAST")
            val searches = fresh.loadClass(type.name).getConstructor().newInstance() as Predicate<Path?>
            assertFalse(searches.test(null))
            assumeTrue(NativeLibrary.load(directory), "the native library is not built")
            assertTrue(searches.test(directory))
        }
    }

    /**
     * Whether a search runs natively, after the library is loaded from the folder given.
     *
     * @agent claude-opus-5-6
     */
    class Searches : Predicate<Path?> {
        override fun test(directory: Path?): Boolean {
            directory?.let { NativeLibrary.load(it) }
            val goal = NearDestination(Vec3(8.0, 0.0, 0.0), 1.0)
            return createWalkSearch(Terrain(Unread), Vec3(0.0, 0.0, 0.0), goal, abilities, Limits(64.0)) != null
        }
    }

    /**
     * Whether a flight does, with fields chosen before the library is there.
     *
     * @agent claude-opus-5-6
     */
    class Flights : Predicate<Path?> {
        override fun test(directory: Path?): Boolean {
            if (directory == null) {
                DistanceFields.shared = DistanceFields(FieldChoice.CPU)
            } else {
                NativeLibrary.load(directory)
            }
            val goal = NearDestination(Vec3(8.0, 0.0, 0.0), 1.0)
            val abilities = FlyAbilities.creative(0.05f, isFlying = true)
            val flight = createFlightSearch(Terrain(Unread), Vec3(0.0, 0.0, 0.0), goal, abilities, Limits(64.0))
            return flight != null && DistanceFields.shared.segment.address() != 0L
        }
    }

    private object Unread : LevelBlocks by unread(), SharedSnapshot by unread()

    private companion object {
        val abilities = WalkAbilities(
            canBreak = false,
            canPlace = false,
            placeableBlocks = 0,
            canParkour = false,
            canSprint = true,
            safeFall = 3,
            waterFall = 20,
            breakTicks = { Double.POSITIVE_INFINITY },
            avoid = LongSets.EMPTY_SET,
        )

        inline fun <reified T> unread(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("${method.name} is read")
            } as T
    }
}
