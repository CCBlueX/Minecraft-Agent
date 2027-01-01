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
package net.ccbluex.agent.navigation.run

import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import java.nio.file.Path

/**
 * The same runs as the library finds them, which only knows blocks the game copied.
 *
 * @agent claude-opus-5-6
 */
internal class NativeRunningTest : RunningTest() {

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path.of("")), "the native library is not built")
    }

    override fun copy(world: TestWorld): LevelBlocks = world.snapshot()
}
