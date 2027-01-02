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

package net.ccbluex.agent.v26_4_1.fabric.gametest
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.run.RunSearch
import net.ccbluex.agent.navigation.run.Speedrun
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.v26_4_1.fabric.ClientNavigation
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.ServerGameTest
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.util.function.Consumer

private const val TIMEOUT = 600
private const val LEEWAY = 6

/**
 * A speedrun over single blocks, slime and ice, past a bush and a cobweb, ends where the player touches a box in the
 * air, and takes no longer than the run the search found.
 *
 * @agent claude-opus-5-6
 */
internal val speedrun: GameTestScope.() -> Unit = {
    val y = origin.y + 8
    buildCourse(y)
    moveTo(Vec3(0.5, y + 1.0, 0.5), yRot = -90f)

    var search: RunSearch? = null
    var ticks = 0
    var ending: Ending? = null
    lateinit var navigation: ClientNavigation
    val counter = Consumer<LocalPlayer> {
        val running = navigation.navigator.runSearch
        if (running != null) search = running else if (search != null && navigation.navigator.isInProgress) ticks++
    }
    context.onClient {
        navigation = ClientNavigation(
            KeyTiming.body(),
            KeyTiming.options(Options(speedrun = Speedrun().withThinkTicks(100))),
        )
        GameTicks.afterInput.addIfAbsent(counter)
        navigation.navigator.moveTo(
            BoxDestination(AABB(28.0, y + 2.5, 2.0, 29.0, y + 3.5, 3.0)),
        ) { ending = it }
    }

    try {
        await(context, TIMEOUT, "The run did not end") { context.fromClient { !navigation.navigator.isInProgress } }
        check(ending == Ending.ARRIVED) { "The run ended $ending" }
        val run = checkNotNull(search?.run) { "No run was found" }
        check(ticks <= run.ticks.size + LEEWAY) { "The run took $ticks ticks instead of ${run.ticks.size}" }
        logTicks("speedrun of ${run.ticks.size} ticks", ticks)
    } finally {
        context.onClient {
            GameTicks.afterInput.remove(counter)
            navigation.navigator.stop()
        }
    }
}

/**
 * @agent claude-opus-5-6
 */
public class SpeedrunGameTest : ServerGameTest(speedrun)

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.buildCourse(y: Int) {
    fillArea(BlockPos(-5, y - 6, -8), BlockPos(35, y + 8, 12), "minecraft:air")
    fill(BlockPos(-5, y - 8, -8), BlockPos(35, y - 7, 12), "minecraft:water")
    fill(BlockPos(-1, y, -1), BlockPos(1, y, 1), "minecraft:stone")
    setBlock(BlockPos(5, y, 0), "minecraft:stone")
    setBlock(BlockPos(9, y, 1), "minecraft:slime_block")
    setBlock(BlockPos(13, y + 1, 1), "minecraft:stone")
    setBlock(BlockPos(13, y + 2, 2), "minecraft:sweet_berry_bush")
    fill(BlockPos(16, y, 0), BlockPos(20, y, 2), "minecraft:packed_ice")
    setBlock(BlockPos(18, y + 3, 3), "minecraft:cobweb")
    setBlock(BlockPos(24, y, 2), "minecraft:stone")
    fill(BlockPos(27, y, 1), BlockPos(30, y, 4), "minecraft:stone")
    awaitServer("block 30 $y 4 minecraft:stone")
}
