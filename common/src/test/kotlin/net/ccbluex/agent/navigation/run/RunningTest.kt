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
import net.ccbluex.agent.math.Mth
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
import net.ccbluex.agent.pathfinder.run.Run
import net.ccbluex.agent.pathfinder.terrain.MotionGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A player on an island course, with a [Options.speedrun], moved by the keys and the view the navigator asks for.
 *
 * @agent claude-opus-5-6
 */
internal class RunningTest {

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
    private inner class Host(
        private val isClient: Boolean = true,
        speedrun: Speedrun? = Speedrun(),
        private val maxTurn: Float = 180f,
        private val courseWorld: TestWorld = world,
        private val start: Vec3 = START,
        startXRot: Float = 0f,
    ) {
        val player = TestLevel(courseWorld).player(start, 90f).also { it.xRot = startXRot }
        private val terrain = courseWorld.terrain()
        val motion = PlayerMotion(MotionGrid(terrain)).also {
            it.reset(start, PlayerMotion.RESTING, onGround = true)
        }
        private var view = player.yRot
        private var viewXRot = player.xRot
        private val base = TestBody(player)
        val navigator = Navigator(object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = courseWorld
            }
            override val traits = BodyTraits(exactSimulation = false, navigatesInMovementTick = isClient)
            override val turnSpeed = minOf(maxTurn, super.turnSpeed)

            override fun look(rotation: ViewRotation, purpose: LookPurpose) {
                view = player.yRot + Mth.wrapDegrees(rotation.yRot - player.yRot).coerceIn(-maxTurn, maxTurn)
                viewXRot = player.xRot + (rotation.xRot - player.xRot).coerceIn(-maxTurn, maxTurn)
            }
        }, Options(riskyJumps = true, speedrun = speedrun))

        val position: Vec3
            get() = motion.position
        val hasStarted: Boolean
            get() = position.distanceTo(start) > 0.05

        /**
         * Moves to [destination], without one on with what the navigator was told.
         */
        fun tick(destination: Destination? = NearDestination(GOAL, RADIUS)) {
            if (!isClient) {
                player.yRot = view
                player.xRot = viewXRot
            }
            if (destination == null) navigator.tick() else navigator.navigate(destination)
            val pressedYRot = player.yRot
            if (isClient) {
                player.yRot = view
                player.xRot = viewXRot
            }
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

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `cancel keeps a run found before the next tick`() {
        val host = Host()
        val search = host.navigator.searchRun(TestWorld.feet(-1, 1, 0), RADIUS, Speedrun().withBudget(100_000))
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (search.progress < 1f && search.run == null && System.nanoTime() - limit < 0L) {
            search.tick()
            val slice = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200)
            while (search.progress < 1f && System.nanoTime() - slice < 0L) {
                Thread.sleep(5)
            }
        }
        assertEquals(1f, search.progress)
        assertNull(search.run)
        search.cancel()
        assertNotNull(search.run)
    }

    /**
     * @agent gemini-4-neon
     */
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `a host that turns slower than 36 degrees a tick completes the run`(isClient: Boolean) {
        val host = Host(isClient, Speedrun().withTurnSpeed(10f), maxTurn = 10f)
        host.tickUntil("started") { host.hasStarted }
        val ticks = host.tickUntil("arrived") { host.position.closerThan(GOAL, RADIUS) }
        assertTrue(ticks < 80, "Took $ticks ticks")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a finished search frees its snapshot and leaves running searches`() {
        val snapshots = ArrayList<WeakReference<LevelBlocks>>()
        val player = TestLevel(world).player(START, 90f)
        val base = TestBody(player)
        val navigator = Navigator(object : Body by base {
            override val level: Level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
                    object : LevelBlocks by world {}.also { snapshots += WeakReference(it) }
            }
        }, Options(riskyJumps = true, speedrun = Speedrun()))

        val (finishedSearch, run) = finishSearch(navigator, snapshots)
        assertFreed(finishedSearch, "finished search kept alive by navigator")
        val cancelledSearch = cancelSearch(navigator, snapshots)
        assertFreed(cancelledSearch, "cancelled search kept alive by navigator")
        Reference.reachabilityFence(run)
        Reference.reachabilityFence(navigator)
    }

    private fun finishSearch(
        navigator: Navigator,
        snapshots: List<WeakReference<LevelBlocks>>,
    ): Pair<WeakReference<RunSearch>, Run> {
        val search = navigator.searchRun(TestWorld.feet(-1, 1, 0), RADIUS, Speedrun().withBudget(100_000))
        while (!search.tick()) Thread.sleep(20)
        val run = checkNotNull(search.run)
        assertFreed(snapshots.last(), "snapshot kept alive by finished search or run")
        Reference.reachabilityFence(search)
        return WeakReference(search) to run
    }

    private fun cancelSearch(
        navigator: Navigator,
        snapshots: List<WeakReference<LevelBlocks>>,
    ): WeakReference<RunSearch> {
        val search = navigator.searchRun(TestWorld.feet(-1, 1, 0), RADIUS, Speedrun().withBudget(100_000))
        search.cancel()
        assertFreed(snapshots.last(), "snapshot kept alive by cancelled search")
        Reference.reachabilityFence(search)
        return WeakReference(search)
    }

    private fun assertFreed(reference: WeakReference<*>, message: String) {
        val memory = ManagementFactory.getMemoryMXBean()
        assertTrue(
            (1..15).any {
                memory.gc()
                Thread.sleep(20)
                reference.refersTo(null)
            },
            message,
        )
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(floats = [-60f, 60f])
    fun `a player swims its run with a level view`(xRot: Float) {
        val pool = TestWorld().fill(0, -1, -2, 11, 4, 2).fill(0, 2, -1, 11, 4, 1, TestWorld.AIR)
            .fill(3, 0, -1, 8, 1, 1, Blocks.WATER.defaultBlockState())
        val goal = TestWorld.feet(10, 2, 0)
        val host = Host(courseWorld = pool, start = TestWorld.feet(0, 2, 0), startXRot = xRot)
        var swimTicks = 0
        host.tickUntil("arrived", NearDestination(goal, RADIUS)) {
            if (host.motion.isSwimming) {
                swimTicks++
                assertEquals(0f, host.player.xRot)
            }
            host.position.closerThan(goal, RADIUS)
        }
        assertTrue(swimTicks > 5, "Swam for $swimTicks ticks")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a player walks onto a block to touch a wide box over its head`() {
        val hall = TestWorld().fill(-2, 0, -6, 14, 0, 6).set(9, 1, 2, TestWorld.STONE)
        val box = BoxDestination(AABB(4.0, 3.2, -3.0, 10.0, 4.0, 4.0))
        val host = Host(speedrun = null, courseWorld = hall, start = TestWorld.feet(0, 1, 0))
        host.tickUntil("arrived", box) { box.isReached(host.position) }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a run never turns faster than the body`() {
        val host = Host(isClient = false, maxTurn = 20f)
        val search = host.navigator.searchRun(GOAL, RADIUS, Speedrun().withBudget(1_000_000))
        while (!search.tick()) Thread.sleep(20)
        val turns = checkNotNull(search.run).ticks.zipWithNext { from, to -> abs(Mth.wrapDegrees(to.yRot - from.yRot)) }
        assertTrue(turns.max() < 20.01f, "Turned ${turns.max()}")
    }
}
