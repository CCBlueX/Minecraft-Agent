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

import net.ccbluex.agent.navigation.walk.FollowerTest
import net.ccbluex.agent.navigation.walk.ParkourRunTest
import net.ccbluex.agent.pathfinder.Searcher
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.WalkJumpTest
import net.ccbluex.agent.pathfinder.WalkRoutingTest
import net.ccbluex.agent.pathfinder.WalkStageTest
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path

/**
 * @agent claude-opus-5-6
 */
class NativeWalkRoutingTest : WalkRoutingTest() {
    override val searcher get() = Searcher.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
class NativeWalkJumpTest : WalkJumpTest() {
    override val searcher get() = Searcher.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
class NativeWalkStageTest : WalkStageTest() {
    override val searcher get() = Searcher.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
internal class NativeFollowerTest : FollowerTest() {
    override val searcher get() = Searcher.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
internal class NativeParkourRunTest : ParkourRunTest() {
    override fun blocks(world: TestWorld): LevelBlocks {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        return world.snapshot()
    }
}
