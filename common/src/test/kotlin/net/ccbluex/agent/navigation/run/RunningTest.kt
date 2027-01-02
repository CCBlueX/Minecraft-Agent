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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.follow
import net.ccbluex.agent.navigation.tickInput
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.MotionGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A player on an island course, with a [Options.speedrun], moved by the keys and the view the navigator asks for.
 *
 * @agent claude-opus-5-6
 */
internal open class RunningTest {

    /**
     * The blocks as the searches get them.
     */
    protected open fun copy(world: TestWorld): LevelBlocks = world


    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 900
        private const val RADIUS = 0.6
        private val START = TestWorld.feet(-3, 1, 0)
        private val GOAL = TestWorld.feet(21, 1, 0)
    }

    private val world = TestWorld()
        .fill(-4, 0, 0, 2, 0, 1).fill(6, 0, 0, 8, 0, 1).fill(11, 0, 0, 13, 0, 1).fill(16, 0, 0, 21, 0, 1)

    /**
     * A client turns the player before it moves, a server with the view asked for a tick ago. While the player stands,
     * its ticks last as long as the game's, so the searches get their time.
     */
    private inner class Host(private val isClient: Boolean = true, speedrun: Speedrun? = Speedrun()) {
        val player = TestLevel(world).player(START, 90f)
        private val terrain = world.terrain()
        private val motion = PlayerMotion(MotionGrid(terrain)).also {
            it.reset(START, PlayerMotion.RESTING, onGround = true)
        }
        private var view = player.yRot
        private val base = TestBody(player)
        val navigator = Navigator(object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = copy(world)
            }
            override val traits = BodyTraits(exactSimulation = false, navigatesInMovementTick = isClient)

            override fun look(rotation: ViewRotation, purpose: LookPurpose) {
                view = rotation.yRot
            }
        }, Options(riskyJumps = true, speedrun = speedrun))

        val position: Vec3
            get() = motion.position
        val hasStarted: Boolean
            get() = position.distanceTo(START) > 0.05

        /**
         * Moves to [destination], without one on with what the navigator was told.
         */
        fun tick(destination: Destination? = NearDestination(GOAL, RADIUS)) {
            if (!isClient) player.yRot = view
            if (destination == null) navigator.tick() else navigator.navigate(destination)
            val pressedYRot = player.yRot
            if (isClient) player.yRot = view
            motion.tickInput(player.yRot, base.pressed.turned(pressedYRot, player.yRot))
            player.follow(motion)
            if (motion.horizontalSpeed == 0.0) Thread.sleep(50)
        }

        fun lower(from: BlockPos, to: BlockPos) {
            for (pos in BlockPos.betweenClosed(from, to)) {
                set(pos, TestWorld.AIR)
                set(pos.below(), TestWorld.STONE)
            }
        }

        private fun set(pos: BlockPos, state: BlockState) {
            world.set(pos.x, pos.y, pos.z, state)
            terrain.invalidate(pos, state)
            navigator.blockChanged(pos)
        }

        fun tickUntil(
            what: String,
            destination: Destination? = NearDestination(GOAL, RADIUS),
            isDone: () -> Boolean,
        ): Int {
            repeat(MAX_TICKS) { tick ->
                if (isDone()) return tick
                tick(destination)
                assertTrue(position.y > -0.5, "Fell at $position")
            }
            error("Never $what, at $position")
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `the player stands until its run is worked out and never stops on it`(isClient: Boolean) {
        val host = Host(isClient)
        host.tickUntil("started") { host.hasStarted }
        val ticks = host.tickUntil("arrived") { host.position.closerThan(GOAL, RADIUS) }
        assertTrue(ticks < 80, "Took $ticks ticks")
    }

    @Test
    fun `the player walks on where the blocks of its run are moved`() {
        val host = Host()
        host.tickUntil("came to the second island") { host.position.x > 6 }
        host.lower(BlockPos(11, 0, 0), BlockPos(13, 0, 1))
        host.tickUntil("arrived") { host.position.closerThan(GOAL, RADIUS) }
    }

    @Test
    fun `the player runs on with an elytra on`() {
        val host = Host()
        host.player.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.ELYTRA))
        host.tickUntil("started") { host.hasStarted }
        val ticks = host.tickUntil("arrived") { host.position.closerThan(GOAL, RADIUS) }
        assertTrue(ticks < 80, "Took $ticks ticks")
    }

    @Test
    fun `the player ends its hop before it turns to another goal`() {
        world.fill(6, 0, 0, 6, 0, 1, TestWorld.AIR)
        val host = Host()
        host.tickUntil("jumped off") { host.position.x > 2 && host.position.y > 1 }
        val other = TestWorld.feet(8, 1, 0)
        host.tickUntil("arrived", NearDestination(other, RADIUS)) { host.position.closerThan(other, RADIUS) }
    }

    @Test
    fun `the player touches a box in the air`() {
        val host = Host()
        val box = BoxDestination(AABB(18.0, 3.2, 0.0, 19.0, 4.0, 1.0))
        var ending: Ending? = null
        host.navigator.moveTo(box) { ending = it }
        host.tickUntil("arrived", destination = null) { ending != null }
        assertEquals(Ending.ARRIVED, ending)
        assertTrue(box.isReached(host.position))
    }

    @Test
    fun `a host gets a run without playing it`() {
        val host = Host()
        val search = host.navigator.searchRun(GOAL, RADIUS)
        while (!search.tick()) Thread.sleep(50)
        assertFalse(host.hasStarted)
        assertTrue(checkNotNull(search.run).ticks.last().position.closerThan(GOAL, RADIUS))
    }

    @Test
    fun `a player whose search is cancelled starts with the best run so far`() {
        val host = Host(speedrun = Speedrun().withThinkTicks(MAX_TICKS).withBudget(Long.MAX_VALUE))
        host.tickUntil("found a run") { host.navigator.runSearch?.run != null }
        host.navigator.runSearch?.cancel()
        assertTrue(host.tickUntil("started") { host.hasStarted } < 20)
        host.tickUntil("arrived") { host.position.closerThan(GOAL, RADIUS) }
    }

    @Test
    fun `a player finds its way while twenty others work out runs`() {
        val others = List(20) { Host() }
        others.forEach { it.tickUntil("searched") { it.navigator.runSearch != null } }
        val host = Host(speedrun = null)
        val ticks = host.tickUntil("started") {
            others.forEach { it.tick() }
            host.hasStarted
        }
        assertTrue(ticks < 20, "Stood for $ticks ticks")
    }

    @Test
    fun `a player with a guard walks`() {
        val host = Host()
        host.navigator.guard = { it }
        assertTrue(host.tickUntil("started") { host.hasStarted } < 20)
    }

    @Test
    fun `a goal that moves is walked to`() {
        val host = Host()
        repeat(3) { host.tick() }
        assertFalse(host.hasStarted)
        val moved = GOAL.add(-2.0, 0.0, 0.0)
        val ticks = host.tickUntil("started", NearDestination(moved, RADIUS)) { host.hasStarted }
        assertTrue(ticks < 20, "Stood for $ticks ticks")
        host.tickUntil("arrived", NearDestination(moved, RADIUS)) { host.position.closerThan(moved, RADIUS) }
    }
}
