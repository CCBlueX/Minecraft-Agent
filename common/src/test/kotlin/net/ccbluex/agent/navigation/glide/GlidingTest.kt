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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.simulation.ElytraMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.slf4j.LoggerFactory
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests [Gliding] rocket boost preservation on retarget and contact reset on halt.
 *
 * @agent gemini-4-neon
 */
internal class GlidingTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val CAVERN_GOAL = Vec3(5.5, 70.0, 590.5)
    }

    @Test
    fun `retarget preserves remaining rocket boost ticks without firing another firework`() {
        val world = TestWorld()
        val handle = TestLevel(world).player(Vec3(0.5, 100.0, 0.5))
        handle.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.ELYTRA))
        handle.inventory.setItem(0, ItemStack(Items.FIREWORK_ROCKET, 4))
        handle.setOnGround(false)
        handle.startFallFlying()

        var rocketsUsed = 0
        val base = TestBody(handle)
        val body = object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
            }

            override fun useItem(hand: InteractionHand): Boolean {
                rocketsUsed++
                return true
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("Test"),
        )
        val gliding = Gliding(context)
        val abilities = GlideAbilities(rockets = 4, rocketTicks = 20, glideTicks = 2000)

        gliding.navigate(
            goal = Vec3(50.5, 100.0, 0.5),
            radius = 2.0,
            abilities = abilities,
            direct = false,
            frameYRot = 0f,
        )
        assertEquals(1, rocketsUsed)

        gliding.navigate(
            goal = Vec3(50.5, 100.0, 20.5),
            radius = 2.0,
            abilities = abilities,
            direct = false,
            frameYRot = 0f,
        )
        assertEquals(1, rocketsUsed)
    }

    @Test
    fun `halt resets glide contacts so touching the same block later notifies again`() {
        val world = TestWorld.flat()
        val handle = TestLevel(world).player(Vec3(0.5, 1.0, 0.5))
        val base = handle.toAgent()
        val glidingPlayer = object : Player by base {
            override val isFallFlying = true
            override val verticalCollision = true
            override val verticalCollisionBelow = true
            override fun onGround() = false
        }
        val body = object : Body by TestBody(handle) {
            override val player: Player = glidingPlayer
        }
        val touches = ArrayList<Pair<BlockPos, Direction>>()
        val listener = object : Listener {
            override fun touched(pos: BlockPos, direction: Direction) {
                touches += pos to direction
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(listener),
            options = { Options() },
            listener = listener,
            logger = LoggerFactory.getLogger("Test"),
        )
        val gliding = Gliding(context)

        gliding.navigate(
            goal = Vec3(20.5, 1.0, 0.5),
            radius = 2.0,
            abilities = null,
            direct = false,
            frameYRot = 0f,
        )
        assertEquals(listOf(BlockPos(0, 0, 0) to Direction.DOWN), touches)

        gliding.halt()
        gliding.navigate(
            goal = Vec3(20.5, 1.0, 0.5),
            radius = 2.0,
            abilities = null,
            direct = false,
            frameYRot = 0f,
        )
        assertEquals(2, touches.size)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a glide taken over at speed gets its route`() {
        val end = glideThroughCavern(viewDistance = 5, speed = 0.9)
        assertTrue(end.distanceTo(CAVERN_GOAL) < 4.0, "touched a block at $end")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a goal in chunks not loaded yet is glided to in stages`() {
        for (viewDistance in 2..3) {
            val end = glideThroughCavern(viewDistance, speed = 1.85)
            assertTrue(end.distanceTo(CAVERN_GOAL) < 4.0, "touched a block at $end, seeing $viewDistance chunks")
        }
    }

    /**
     * Glides down the last rooms of a cavern of which [viewDistance] chunks ahead are loaded, to the first block
     * touched.
     *
     * @agent claude-opus-5-6
     */
    private fun glideThroughCavern(viewDistance: Int, speed: Double): Vec3 {
        var position = Vec3(0.5, 95.0, 396.5)
        var motion = Vec3(0.0, -0.15, speed)
        val world = TestWorld { _, z -> z shr 4 <= (position.z.toInt() shr 4) + viewDistance }
            .fill(-22, 68, 388, 22, 112, 602)
            .fill(-20, 84, 390, 10, 110, 480, TestWorld.AIR)
            .fill(-10, 76, 470, 20, 100, 560, TestWorld.AIR)
            .fill(-10, 70, 550, 20, 95, 600, TestWorld.AIR)
            .fill(4, 76, 510, 7, 100, 513)
        val terrain = world.terrain()
        val handle = TestLevel(world).player(position)
        handle.setOnGround(false)
        handle.startFallFlying()
        val base = TestBody(handle)
        val body = object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) =
                    object : LevelBlocks by world {
                        private val lastChunk = (position.z.toInt() shr 4) + viewDistance

                        override fun isKnown(x: Int, y: Int, z: Int) = z shr 4 <= lastChunk
                    }
            }
        }
        val gliding = Gliding(
            NavigationContext(
                body = body,
                route = RouteReport(Listener.NONE),
                options = { Options(glideClearance = 1.0) },
                listener = Listener.NONE,
                logger = LoggerFactory.getLogger("Test"),
            ),
        )
        val abilities = GlideAbilities(rockets = 0, rocketTicks = 20, glideTicks = 400)
        repeat(600) {
            handle.snapTo(position.toMinecraft())
            handle.deltaMovement = motion.toMinecraft()
            gliding.navigate(CAVERN_GOAL, radius = 1.5, abilities, direct = false, frameYRot = 0f)
            ForkJoinPool.commonPool().awaitQuiescence(1, TimeUnit.SECONDS)
            val look = checkNotNull(base.looked)
            motion = ElytraMotion.updateFallFlyingMovement(motion, look.yRot, look.xRot, false)
            position = position.add(motion)
            if (!terrain.isClear(Passage.box(position, 0.0))) {
                return position
            }
        }
        return position
    }
}
