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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.WalkingBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoorHingeSide
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.test.assertEquals

/**
 * A walk through an open door, whose panel stands in the doorway on the side of its hinge.
 *
 * @agent claude-opus-5-6
 */
internal class DoorwayTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun throughDoor(hinge: DoorHingeSide, facing: Direction, start: Vec3, goal: Vec3): Ending? {
        val lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing.toMinecraft())
            .setValue(DoorBlock.HINGE, hinge).setValue(DoorBlock.OPEN, true)
        val world = TestWorld.flat().fill(5, 1, -20, 5, 3, 20)
        world.set(5, 1, 0, lower).set(5, 2, 0, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
        return WalkingBody(world, start).walkTo(goal, 0.5, ticks = 100)
    }

    @ParameterizedTest
    @EnumSource(DoorHingeSide::class)
    fun `does not catch on the panel of an open door`(hinge: DoorHingeSide) {
        for (facing in listOf(Direction.EAST, Direction.WEST)) {
            for (aside in -20..20 step 2) {
                val z = 0.5 + aside / 100.0
                for (away in listOf(1.0, 4.0)) {
                    val there = throughDoor(hinge, facing, Vec3(5.5 - away, 1.0, z), Vec3(9.5, 1.0, 0.5))
                    val back = throughDoor(hinge, facing, Vec3(5.5 + away, 1.0, z), Vec3(1.5, 1.0, 0.5))
                    val how = "$facing $hinge from z $z, $away away"
                    assertEquals(Ending.ARRIVED to Ending.ARRIVED, there to back, how)
                }
            }
        }
    }
}
