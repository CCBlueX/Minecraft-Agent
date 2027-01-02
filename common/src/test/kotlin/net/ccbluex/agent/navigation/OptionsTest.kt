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

package net.ccbluex.agent.navigation

import it.unimi.dsi.fastutil.longs.LongSet
import it.unimi.dsi.fastutil.longs.LongSets
import net.ccbluex.agent.navigation.run.Speedrun
import org.junit.jupiter.api.Test
import kotlin.jvm.internal.DefaultConstructorMarker
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 */
internal class OptionsTest {

    private val bool = checkNotNull(Boolean::class.javaPrimitiveType)
    private val int = checkNotNull(Int::class.javaPrimitiveType)
    private val float = checkNotNull(Float::class.javaPrimitiveType)
    private val double = checkNotNull(Double::class.javaPrimitiveType)

    private val legacyTypes = arrayOf<Class<*>>(
        bool,
        bool,
        bool,
        bool,
        int,
        int,
        bool,
        bool,
        bool,
        bool,
        float,
        float,
        float,
        bool,
        bool,
        PlaceableBlocks::class.java,
        bool,
        double,
        int,
        int,
        Bridging::class.java,
        bool,
        BreakableBlocks::class.java,
        bool,
        bool,
        LongSet::class.java,
    )

    private fun legacyArgs(canBreak: Boolean = false, canPlace: Boolean = false): Array<Any?> = arrayOf(
        canBreak, canPlace, true, false, 3, 64, true, true, true, true, 10f, 4f, 8f, false, false,
        PlaceableBlocks.DEFAULT, false, 0.0, 0, 0, Bridging.AUTO, false, BreakableBlocks.ANY, false, false,
        LongSets.EMPTY_SET,
    )

    @Test
    fun `keeps 1_2_0 constructors for binary compatibility`() {
        val full = Options::class.java.getDeclaredConstructor(*legacyTypes)
        val built = full.newInstance(*legacyArgs(canBreak = true))
        assertTrue(built.canBreak)
        assertNull(built.speedrun)

        val defaultCtor = Options::class.java.getDeclaredConstructor(
            *legacyTypes,
            int,
            DefaultConstructorMarker::class.java,
        )
        val allExceptFirst = ((1 shl 26) - 1) and 1.inv()
        val defaulted = defaultCtor.newInstance(*legacyArgs(canBreak = true), allExceptFirst, null)
        assertTrue(defaulted.canBreak)
        assertEquals(64, defaulted.pathRange)
        assertNull(defaulted.speedrun)
    }

    @Test
    fun `keeps 1_2_0 copy methods for binary compatibility`() {
        val speedrun = Speedrun().withBudget(1000)
        val base = Options(speedrun = speedrun)

        val copy = Options::class.java.getDeclaredMethod("copy", *legacyTypes)
        val copied = copy.invoke(base, *legacyArgs(canPlace = true)) as Options
        assertTrue(copied.canPlace)
        assertEquals(speedrun, copied.speedrun)

        val copyDefault = Options::class.java.getDeclaredMethod(
            "copy\$default",
            Options::class.java,
            *legacyTypes,
            int,
            Any::class.java,
        )
        val allExceptSecond = ((1 shl 26) - 1) and 2.inv()
        val copiedDefault = copyDefault.invoke(
            null,
            base,
            *legacyArgs(canPlace = true),
            allExceptSecond,
            null,
        ) as Options
        assertTrue(copiedDefault.canPlace)
        assertEquals(speedrun, copiedDefault.speedrun)
    }
}
