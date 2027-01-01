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
import net.ccbluex.agent.world.Level
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.skeleton.Skeleton
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.math.abs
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

    @Test
    fun `digs in away from lava and magma`() {
        for (hot in listOf(Blocks.MAGMA_BLOCK, Blocks.LAVA)) {
            val world = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.STONE.defaultBlockState())
                .fill(1, 0, 0, 2, 0, 0, hot.defaultBlockState())
            val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
            harness.run { takeCover() }
            val feet = harness.agent.body.player.blockPosition()
            assertEquals(true, feet.x < 0 || feet.x > 3 || abs(feet.z) > 1, "digs in at $feet")
        }
    }

    @Test
    fun `takes cover from an archer`() {
        val world = TestWorld().fill(-12, 0, -12, 16, 0, 12, Blocks.STONE.defaultBlockState())
            .fill(2, 1, 3, 2, 3, 7, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        val skeleton = Skeleton(EntityTypes.SKELETON, harness.mcLevel).apply { setPos(12.5, 1.0, 0.5) }
        harness.mcLevel.add(skeleton)
        assertEquals(true, harness.mcPlayer.hasLineOfSight(skeleton))
        harness.run { takeCover() }
        assertEquals(false, harness.mcPlayer.hasLineOfSight(skeleton))
    }

    @Test
    fun `fights in the Nether only what comes for it`() {
        fun fights(distance: Double, monster: (TestLevel) -> Mob): Boolean {
            val world = TestWorld().fill(-20, 0, -20, 20, 0, 20, Blocks.NETHERRACK.defaultBlockState())
            val harness = SpeedrunHarness(world, BlockPos(0, 1, 0), Level.NETHER)
            harness.mcLevel.add(monster(harness.mcLevel).apply { setPos(0.5 + distance, 1.0, 0.5) })
            return Dangers().tick(harness.agent, sheltered = false)
        }
        assertEquals(true, fights(3.0) { Piglin(EntityTypes.PIGLIN, it) })
        assertEquals(false, fights(7.0) { Piglin(EntityTypes.PIGLIN, it) })
        assertEquals(false, fights(3.0) { ZombifiedPiglin(EntityTypes.ZOMBIFIED_PIGLIN, it) })
    }

    @Test
    fun `gives up a monster it cannot get at`() {
        val world = TestWorld().fill(-2, 0, -2, 2, 0, 2, Blocks.STONE.defaultBlockState())
            .fill(7, 0, -2, 9, 0, 2, Blocks.STONE.defaultBlockState())
            .fill(-9, 6, -9, 9, 6, 9, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.STONE_SWORD)
        harness.mcLevel.add(Zombie(EntityTypes.ZOMBIE, harness.mcLevel).apply { setPos(7.5, 1.0, 0.5) })
        val dangers = Dangers()
        val busy = harness.run {
            (0 until 400).count {
                waitTicks(1)
                dangers.tick(this, sheltered = false)
            }
        }
        assertEquals(true, busy in 1..210, "busy for $busy ticks")
    }
}
