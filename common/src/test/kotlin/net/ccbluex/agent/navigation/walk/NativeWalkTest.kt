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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.level.SectionCache
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.core.BlockPos as McBlockPos
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Bots the game moves walk the same courses by the library and by Kotlin, and go on after what pushes them about.
 *
 * @agent claude-opus-5-6
 */
internal class NativeWalkTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 900

        /**
         * Digging and clicking keep the time of a clock, which runs slower than the ticks of a test.
         */
        private val TIMED = setOf("tunnel", "doors")

        @JvmStatic
        fun courses() = WalkCourse.ALL.filterNot { it.name in TIMED }

        private fun course(name: String) = WalkCourse.ALL.first { it.name == name }
    }

    private class Walk(
        private val course: WalkCourse,
        isNative: Boolean,
        turning: Turning = Turning.linear(Turning.CALM_TURN),
        known: (x: Int, z: Int) -> Boolean = { _, _ -> true },
    ) {
        val level = TestLevel(course.world(known), isClientSide = true)
        val body = SimulatedBody(
            level, Vec3.atBottomCenterOf(course.start.offset(0, WalkCourse.GROUND, 0)), isNative, turning,
        )
        val navigator = Navigator(
            body, Options(canPlace = course.canPlace, canBreak = course.canBreak), Listener.NONE, Runnable::run,
        )
        /**
         * The ticks to the goal, with [each] before every one.
         */
        fun run(each: Walk.(tick: Int) -> Unit = {}): Int {
            if (course.canPlace) body.handle.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 32))
            var ending: Ending? = null
            navigator.moveTo(BlockDestination(listOf(course.goal.offset(0, WalkCourse.GROUND, 0)))) { ending = it }
            repeat(MAX_TICKS) { tick ->
                each(tick)
                body.level.copyAtOnce()
                body.confirm(navigator)
                body.turn()
                navigator.tick()
                ending?.let {
                    assertEquals(Ending.ARRIVED, it, "$course after $tick ticks at ${body.handle.position()}")
                    return tick
                }
                body.move()
                course.changeLater(level, tick)
            }
            error("$course did not end, at ${body.handle.position()}")
        }
    }

    private fun load() = assumeTrue(NativeLibrary.load(Path.of("")), "the native library is not built")

    @ParameterizedTest
    @MethodSource("courses")
    fun `is as fast as the walk of Kotlin`(course: WalkCourse) {
        load()
        val native = Walk(course, isNative = true).run()
        val kotlin = Walk(course, isNative = false).run()
        assertTrue(native <= kotlin + 10, "$native ticks natively, $kotlin on Kotlin")
    }

    @Test
    fun `finds its way around a wall nobody reported`() {
        load()
        val (native, kotlin) = listOf(true, false).map { isNative ->
            Walk(course("plain"), isNative).run { tick ->
                if (tick != 40) return@run
                for (x in -4..1) {
                    for (y in 0..2) {
                        val pos = McBlockPos(x, WalkCourse.GROUND + y, 24)
                        level.change(pos, Blocks.STONE.defaultBlockState(), isReported = false)
                    }
                }
            }
        }
        assertTrue(native <= kotlin + 10, "$native ticks natively, $kotlin on Kotlin")
    }

    @Test
    fun `doors are opened on the way`() {
        load()
        Walk(course("doors"), isNative = true).run()
    }

    @Test
    fun `doors are clicked without sneaking`() {
        load()
        Walk(course("doors"), isNative = true).run {
            body.handle.inventory.setItem(0, ItemStack(Items.STICK))
            val feet = BlockPos.containing(body.player.position())
            val isAtDoor = feet.z == 4 || feet.z == 10
            assertTrue(!isAtDoor || !body.pressed.shift, "Sneaked at $feet")
        }
    }

    @Test
    fun `goes on after a hit`() {
        load()
        val (native, kotlin) = listOf(true, false).map { isNative ->
            Walk(course("plain"), isNative).run { tick ->
                if (tick % 40 == 30) body.handle.deltaMovement = McVec3(0.5, 0.4, -0.8)
            }
        }
        assertTrue(native <= kotlin + 10, "$native ticks natively, $kotlin on Kotlin")
    }

    @Test
    fun `a hit beside a drop does not end in it`() {
        load()
        Walk(course("narrow"), isNative = true).run { tick ->
            if (tick == 20) body.handle.deltaMovement = McVec3(0.0, 0.2, -0.3)
            assertTrue(body.handle.y > WalkCourse.GROUND + 10, "Fell at ${body.handle.position()}")
        }
    }

    @Test
    fun `asks the host to hold the edges past a deadly drop`() {
        load()
        val blocks = listOf("fill -1 39 -1 1 39 1 stone_bricks", "fill 0 39 2 0 39 20 stone_bricks")
        val bridge = WalkCourse("bridge", BlockPos(0, 40, 20), blocks, start = BlockPos(0, 40, 0))
        var held = 0
        Walk(bridge, isNative = true).run { if (body.safeWalk) held++ }
        assertTrue(held > 10, "held in $held ticks")
    }

    @Test
    fun `Kotlin forgets where it hopped to before the library walked`() {
        load()
        var (turns, kotlinTicks) = 0 to 3
        Walk(course("walls"), isNative = true, turning = Turning.instant()).run { tick ->
            val player = body.handle
            val isDue = if (turns == 0) tick > 16 else turns == 1 && player.z > 14.0
            if (isDue && !player.onGround()) turns++
            val isKotlin = turns == 0 || turns == 2 && kotlinTicks-- > 0
            navigator.options = navigator.options.copy(minPressTicks = if (isKotlin) 1 else 0)
            val away = abs(Mth.wrapDegrees(player.yRot - player.deltaMovement.toAgent().yRot))
            assertTrue(turns < 2 || away < 90f, "$away degrees away in tick $tick at ${player.position()}")
        }
        assertEquals(2, turns)
    }

    @Test
    fun `goes on where the server sets it back to`() {
        load()
        val ticks = Walk(course("plain"), isNative = true).run { tick ->
            if (tick == 50) {
                body.handle.setPos(body.handle.position().add(1.0, 0.0, -4.0))
                body.handle.deltaMovement = McVec3.ZERO
                navigator.positionCorrected()
            }
        }
        assertTrue(ticks < 170, "Took $ticks ticks")
    }

    @Test
    fun `finds its way from where it was teleported to`() {
        load()
        Walk(course("walls"), isNative = true).run { tick ->
            if (tick == 40) {
                body.handle.setPos(McVec3(-15.5, WalkCourse.GROUND.toDouble(), 2.5))
                body.handle.deltaMovement = McVec3.ZERO
                navigator.positionCorrected()
            }
        }
    }

    @Test
    fun `waits for the chunk it stands in to load again`() {
        load()
        var isLoaded = true
        Walk(course("plain"), isNative = true) { _, z -> isLoaded || z shr 4 != 1 }.run { tick ->
            if (tick == 60 || tick == 100) {
                isLoaded = tick == 100
                for (x in -2..1) SectionCache.columnChanged(level, x, 1)
            }
        }
    }
}
