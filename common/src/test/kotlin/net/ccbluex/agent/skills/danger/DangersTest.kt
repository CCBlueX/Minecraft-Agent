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

package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.tick.waitTicks
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.monster.skeleton.Skeleton
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
class DangersTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private fun flees(monster: (TestLevel) -> Monster): Boolean {
        val world = TestWorld().fill(-20, 0, -20, 20, 0, 20, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.mcLevel.add(monster(harness.mcLevel).apply { setPos(6.5, 1.0, 0.5) })
        val dangers = Dangers()
        harness.run {
            repeat(30) {
                dangers.tick(this, sheltered = false)
                waitTicks(1)
            }
        }
        return harness.mcPlayer.x < -1.0
    }

    @Test
    fun `runs unarmed from a zombie, but not from an archer`() {
        assertEquals(true, flees { Zombie(EntityTypes.ZOMBIE, it) })
        assertEquals(false, flees { Skeleton(EntityTypes.SKELETON, it) })
    }
}
