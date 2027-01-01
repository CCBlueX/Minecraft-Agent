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

package net.ccbluex.agent.skills.gather

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.ItemEntity
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.ItemEntity as McItemEntity
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for item drop collection: falling overhead drops, vanilla 10-tick pickup delay after arrival,
 * bouncing drops that settle away from spawn, and giving up quickly on unreachable ground drops.
 *
 * @agent gemini-4-neon
 */
internal class DropsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
            TestInventories.bootstrap()
        }
    }

    private fun runPickUp(
        world: TestWorld,
        playerPos: Vec3,
        dropPos: Vec3,
        dropOnGround: Boolean,
        limitTicks: Int = 100,
        onTick: (tick: Int, player: McPlayer, drop: McItemEntity) -> Unit,
    ): Pair<Boolean, Int> {
        val level = TestLevel(world)
        val player = level.player(playerPos, 0f).apply { setOnGround(true) }
        val drop = McItemEntity(level, dropPos.x, dropPos.y, dropPos.z, ItemStack(Items.OAK_LOG)).apply {
            setOnGround(dropOnGround)
        }
        level.add(drop)
        val backing = TestBody(player)
        val body = FakeAgentBody(backing).apply {
            instantLook = true
            levelOverride = object : Level by backing.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
            }
        }
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        val scope = TickScope(LoggerFactory.getLogger("DropsTest"))
        var result: Boolean? = null
        scope.launch {
            result = agent.pickUp(drop.toAgent() as ItemEntity, limitTicks)
        }
        var elapsed = 0
        while (result == null && elapsed < limitTicks + 30) {
            elapsed++
            onTick(elapsed, player, drop)
            if (backing.pressed.forward) {
                val yRot = (backing.looked?.yRot ?: player.yRot) * (PI / 180.0)
                val step = 0.22
                player.snapTo(
                    Vec3(player.x - sin(yRot) * step, player.y, player.z + cos(yRot) * step).toMinecraft(),
                    backing.looked?.yRot ?: player.yRot,
                    0f,
                )
                player.setOnGround(true)
            }
            scope.tick()
            agent.navigator.tick()
            if (agent.navigator.isInProgress) Thread.sleep(2)
        }
        return (result ?: false) to elapsed
    }

    @Test
    fun `pickUp waits for an overhead falling log and its 10-tick pickup delay`() {
        val (picked, elapsed) = runPickUp(
            world = TestWorld.flat(),
            playerPos = Vec3(6.5, 1.0, 0.5),
            dropPos = Vec3(6.5, 3.0, 0.5),
            dropOnGround = false,
        ) { tick, player, drop ->
            if (!drop.onGround()) {
                val nextY = (drop.y - 0.35).coerceAtLeast(1.0)
                drop.setPos(drop.x, nextY, drop.z)
                if (nextY <= 1.0) drop.setOnGround(true)
            }
            if (tick >= 10 && player.boundingBox.inflate(1.0, 0.5, 1.0).intersects(drop.boundingBox)) {
                drop.remove(Entity.RemovalReason.DISCARDED)
            }
        }
        assertTrue(picked, "Expected pickUp to wait for falling overhead log and 10-tick pickup delay (t=$elapsed)")
        assertTrue(elapsed in 10..30, "Expected pickup right after 10-tick delay, took $elapsed ticks")
    }

    @Test
    fun `pickUp waits out remaining pickup delay after arriving at a nearby ground drop`() {
        val (picked, elapsed) = runPickUp(
            world = TestWorld.flat(),
            playerPos = Vec3(0.5, 1.0, 0.5),
            dropPos = Vec3(1.1, 1.0, 0.5),
            dropOnGround = true,
        ) { tick, player, drop ->
            if (tick >= 10 && player.boundingBox.inflate(1.0, 0.5, 1.0).intersects(drop.boundingBox)) {
                drop.remove(Entity.RemovalReason.DISCARDED)
            }
        }
        assertTrue(picked, "Expected pickUp to wait out 10-tick delay after arriving at nearby ground drop")
        assertTrue(elapsed in 10..20, "Expected pickup right after 10-tick delay, took $elapsed ticks")
    }

    @Test
    fun `pickUp retargets a midair drop that bounces and lands away from spawn`() {
        val (picked, elapsed) = runPickUp(
            world = TestWorld.flat(),
            playerPos = Vec3(0.5, 1.0, 0.5),
            dropPos = Vec3(3.5, 3.0, 0.5),
            dropOnGround = false,
        ) { tick, player, drop ->
            if (tick <= 6) {
                val frac = tick / 6.0
                drop.setPos(3.5, 3.0 - 2.0 * frac, 0.5 + 2.0 * frac)
                if (tick == 6) drop.setOnGround(true)
            }
            if (tick >= 10 && player.boundingBox.inflate(1.0, 0.5, 1.0).intersects(drop.boundingBox)) {
                drop.remove(Entity.RemovalReason.DISCARDED)
            }
        }
        assertTrue(picked, "Expected pickUp to retarget bounced drop after landing (t=$elapsed)")
    }

    @Test
    fun `pickUp gives up quickly on a settled unreachable drop behind a wall`() {
        val walled = TestWorld.flat()
            .fill(-1, 1, -1, 1, 3, -1)
            .fill(-1, 1, 1, 1, 3, 1)
            .fill(-1, 1, -1, -1, 3, 1)
            .fill(1, 1, -1, 1, 3, 1)
            .fill(-1, 3, -1, 1, 3, 1)
        val (picked, elapsed) = runPickUp(
            world = walled,
            playerPos = Vec3(0.5, 1.0, 0.5),
            dropPos = Vec3(4.5, 1.0, 0.5),
            dropOnGround = true,
            limitTicks = 100,
        ) { _, _, _ -> }
        assertFalse(picked, "Expected sealed-room drop to remain unpicked")
        assertTrue(elapsed < 70, "Expected pickUp to give up well before limitTicks, took $elapsed ticks")
    }
}
