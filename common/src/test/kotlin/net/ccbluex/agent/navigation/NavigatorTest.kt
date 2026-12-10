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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A client makes its navigators while it loads, before there is a player, and keeps them across worlds.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class NavigatorTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `a navigator is made without a player`() {
        val navigator = Navigator(NoPlayerBody)
        assertFalse(navigator.isActing)
    }

    @Test
    fun `breakRefused clears active digging and calls stopDestroy`() {
        val obsidian = Blocks.OBSIDIAN.defaultBlockState()
        val world = TestWorld.flat()
            .fill(0, 1, -1, 4, 3, -1, obsidian)
            .fill(0, 1, 1, 4, 3, 1, obsidian)
            .fill(0, 1, 0, 0, 3, 0, obsidian)
            .fill(4, 1, 0, 4, 3, 0, obsidian)
            .fill(0, 3, -1, 4, 3, 1, obsidian)
            .set(2, 1, 0, TestWorld.STONE)
            .set(2, 2, 0, TestWorld.STONE)
        val player = TestLevel(world).player(Vec3(1.5, 1.0, 0.5), -90f)
        val started = ArrayList<BlockPos>()
        val base = TestBody(player, canDestroy = true)
        val body = object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
            }

            override fun look(rotation: ViewRotation, purpose: LookPurpose) {
                player.yRot = rotation.yRot
                player.xRot = rotation.xRot
                base.look(rotation, purpose)
            }

            override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
                started += pos
                return true
            }
        }
        val navigator = Navigator(body, Options(canBreak = true, canParkour = false))
        val goal = Vec3(3.5, 1.0, 0.5)
        for (tick in 0 until 200) {
            navigator.navigate(goal, 0.8)
            if (started.isNotEmpty()) {
                break
            }
            Thread.sleep(5)
        }
        assertTrue(started.isNotEmpty(), "Navigator did not start breaking the barrier")

        val brokenCount = started.size
        navigator.breakRefused()
        assertEquals(1, base.stopDestroyCalls)

        repeat(10) {
            navigator.navigate(goal, 0.8)
            Thread.sleep(5)
        }
        assertFalse(started.drop(brokenCount).contains(started.first()))
    }

    /**
     * @agent claude-opus-5-5
     */
    private object NoPlayerBody : Body {
        override val player: Player
            get() = error("There is no player")
        override val sentRotation = ViewRotation(0f, 0f)
        override var safeWalk = false
        override val latencyMillis = 0
        override val traits = BodyTraits()
        override val teleporter: Teleporter? = null

        override fun press(input: Input, exact: Boolean) = Unit
        override fun look(rotation: ViewRotation, purpose: LookPurpose) = Unit
        override fun selectHotbarSlot(slot: Int) = Unit
        override fun releaseHotbarSlot() = Unit
        override fun startDestroy(pos: BlockPos, face: Direction) = false
        override fun continueDestroy(pos: BlockPos, face: Direction) = false
        override fun stopDestroy() = Unit
        override fun useItemOn(hand: InteractionHand, hit: BlockHitResult) = false
        override fun useItem(hand: InteractionHand) = false
        override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
            error("There is no player")

        override fun interact(entity: Entity, hand: InteractionHand) = false
        override fun attack(target: Entity) = Unit
        override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit
    }
}
