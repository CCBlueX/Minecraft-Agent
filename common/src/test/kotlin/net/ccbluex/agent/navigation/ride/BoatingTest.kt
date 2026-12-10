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

package net.ccbluex.agent.navigation.ride

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.walk.BlockActions
import net.ccbluex.agent.navigation.walk.Follower
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.vehicle.boat.Boat
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests [Boating] phase timeouts and world change cleanup.
 *
 * @agent gemini-4-neon
 */
internal class BoatingTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun setupCrossing(world: TestWorld = lakeWorld()): Triple<TestLevel, Body, Boating> {
        val level = TestLevel(world)
        val player = level.player(Vec3(1.5, 1.0, 0.5), -90f)
        player.inventory.setItem(0, ItemStack(Items.OAK_BOAT, 1))
        val base = TestBody(player)
        val body = object : Body by base {
            override fun look(rotation: ViewRotation, purpose: LookPurpose) {
                player.yRot = rotation.yRot
                player.xRot = rotation.xRot
                base.look(rotation, purpose)
            }

            override fun useItem(hand: InteractionHand) = true
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options(canBoat = true) },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("Test"),
        )
        return Triple(level, body, Boating(context))
    }

    private fun swimFollower(body: Body): Follower {
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options(canBoat = true) },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("Test"),
        )
        val follower = Follower(context, BlockActions(context))
        val steps = (2..7).map { x ->
            Step(
                from = BlockPos(x - 1, 0, 0),
                to = BlockPos(x, 0, 0),
                move = Move.SWIM,
                feet = Vec3(x + 0.5, 0.0, 0.5),
                breaks = emptyList(),
                places = emptyList(),
                opens = emptyList(),
                cost = 1.0,
            )
        }
        follower.follow(Route(Vec3(1.5, 1.0, 0.5), steps, canReach = true, walkAbilities()), 0)
        return follower
    }

    private fun lakeWorld(): TestWorld {
        val world = TestWorld().fill(-2, 0, -2, 1, 0, 2)
        for (x in 2..12) {
            for (z in -2..2) {
                world.set(x, 0, z, Blocks.WATER.defaultBlockState())
            }
        }
        return world
    }

    @Test
    fun `waitForBoat timeout returns false`() {
        val (_, body, boating) = setupCrossing()
        val follower = swimFollower(body)
        assertTrue(boating.tick(follower))
        assertTrue(boating.tick(follower))
        repeat(10) { assertTrue(boating.tick(follower)) }
        assertFalse(boating.tick(follower))
    }

    @Test
    fun `collect timeout returns false when boat drop lingers out of reach`() {
        val (level, body, boating) = setupCrossing()
        val follower = swimFollower(body)
        assertTrue(boating.tick(follower))
        assertTrue(boating.tick(follower))

        val boat = Boat(EntityTypes.OAK_BOAT, level) { Items.OAK_BOAT }.apply { setPos(3.5, 0.9, 0.5) }
        level.add(boat)
        assertTrue(boating.tick(follower))

        boat.discard()
        assertTrue(boating.tick(follower))
        assertTrue(boating.tick(follower))

        val drop = ItemEntity(level, 5.5, 1.0, 0.5, ItemStack(Items.OAK_BOAT))
        level.add(drop)
        repeat(100) { assertTrue(boating.tick(follower)) }
        assertFalse(boating.tick(follower))
        assertNull(boating.walkTarget)
    }

    @Test
    fun `levelChanged clears active crossing phase and refused water`() {
        val (_, body, boating) = setupCrossing()
        val follower = swimFollower(body)
        repeat(12) { assertTrue(boating.tick(follower)) }
        assertFalse(boating.tick(follower))

        boating.levelChanged()
        assertEquals(true, boating.tick(follower))
    }
}
