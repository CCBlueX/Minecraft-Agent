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

import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.ServerGameTest
import net.ccbluex.gametest.harness.action.give
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs

private const val GOAL_RADIUS = 0.5
private const val MIN_X_ROT = 30f
private const val STRAIGHT_BACK = 20f
private val DIAGONAL = 30f..60f
private const val UNSNEAKED = 0.4
private const val SNEAKED = 0.8
private const val EDGE_SNEAKED = 0.5

/**
 * A survival player bridges over the void with each method of crossing, unhurt: Ninja along a straight bridge and a
 * staircase, godbridging a long one, Breezily and Moonwalk shorter ones, a telly along a 20 block one, one-stacking up
 * three blocks and sneaking all the way in Swift Sneak III leggings; and godbridging a short bridge and a telly
 * when the option asks for them. Each crossing logs its blocks per second. Blocks the server refuses end Ninja
 * for placing at the edge, and a godbridge that falls for one gives the bridge up.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal val walkBridge: GameTestScope.() -> Unit = {
    val placements = Placements()
    lateinit var safe: TestWalker
    lateinit var risky: TestWalker
    lateinit var godbridging: TestWalker
    lateinit var tellying: TestWalker
    context.onClient {
        safe = TestWalker(GOAL_RADIUS, listener = placements, options = Options(canPlace = true))
        risky = TestWalker(GOAL_RADIUS, listener = placements, options = Options(canPlace = true, riskyBridges = true))
        godbridging = TestWalker(
            GOAL_RADIUS,
            listener = placements,
            options = Options(canPlace = true, bridging = Bridging.GODBRIDGE),
        )
        tellying = TestWalker(
            GOAL_RADIUS,
            listener = placements,
            options = Options(canPlace = true, bridging = Bridging.TELLY),
        )
    }

    val y = origin.y + 20
    try {
        buildBridgeCourses(y)
        Refusals.reset()
        Refusals.active = true
        run("effect give $playerName minecraft:saturation infinite 0 true")
        safe.start(context)
        risky.start(context)
        godbridging.start(context)
        tellying.start(context)

        fun cross(walker: TestWalker, start: Vec3, goal: Vec3, method: String) =
            cross(walker = walker, placements = placements, start = start, goal = goal, method = method)

        val ninja = cross(safe, Vec3(1.5, y + 1.0, 0.5), Vec3(14.5, y + 1.0, 0.5), "Ninja")
        check(ninja.lowestXRot >= MIN_X_ROT) { "The view rose to ${ninja.lowestXRot} degrees while bridging" }
        check(ninja.yRotOff < STRAIGHT_BACK) { "Ninja did not bridge backwards: ${ninja.yRotOff} degrees off" }

        cross(safe, Vec3(1.5, y + 1.0, 10.5), Vec3(9.5, y + 1.0, 18.5), "Ninja diagonally")

        val godbridge = cross(godbridging, Vec3(1.5, y + 1.0, -10.5), Vec3(20.5, y + 1.0, -10.5), "Godbridge")
        check(godbridge.yRotOff in DIAGONAL) { "Godbridge did not look diagonally: ${godbridge.yRotOff} degrees off" }
        check(godbridge.sneakShare < UNSNEAKED) { "Godbridge sneaked ${godbridge.sneakShare} of the time" }
        check(godbridge.airborne > 0) { "Godbridge never hopped to reset its timing" }

        val breezily = cross(risky, Vec3(1.5, y + 1.0, -20.5), Vec3(12.5, y + 1.0, -20.5), "Breezily")
        check(breezily.sneakShare < UNSNEAKED) { "Breezily sneaked ${breezily.sneakShare} of the time" }

        val moonwalk = cross(risky, Vec3(1.5, y + 1.0, -30.5), Vec3(11.5, y + 1.0, -24.5), "Moonwalk")
        check(moonwalk.sneakShare < UNSNEAKED) { "Moonwalk sneaked ${moonwalk.sneakShare} of the time" }

        val telly = cross(risky, Vec3(1.5, y + 1.0, 60.5), Vec3(24.5, y + 1.0, 60.5), "Telly")
        check(telly.blocks == TELLY_BRIDGE_GAP) { "Telly placed ${telly.blocks} blocks for a gap of $TELLY_BRIDGE_GAP" }
        check(telly.airborne > 0) { "Telly never jumped" }
        check(telly.throughBlocks == 0) { "Telly clicked ${telly.throughBlocks} blocks through another block" }
        check(telly.blocksPerSecond > godbridge.blocksPerSecond) {
            "Telly bridged ${telly.blocksPerSecond} blocks/s, no faster than godbridging"
        }

        cross(safe, Vec3(1.5, y + 1.0, 20.5), Vec3(9.5, y + 4.0, 20.5), "One-stack")

        val fixed = cross(godbridging, Vec3(1.5, y + 1.0, -40.5), Vec3(12.5, y + 1.0, -40.5), "Godbridge set")
        check(fixed.yRotOff in DIAGONAL) { "Godbridge as the option did not look diagonally: ${fixed.yRotOff}" }

        val tellySet = cross(tellying, Vec3(1.5, y + 1.0, 70.5), Vec3(24.5, y + 1.0, 70.5), "Telly set")
        check(tellySet.blocks == TELLY_BRIDGE_GAP) {
            "Telly as the option placed ${tellySet.blocks} blocks for $TELLY_BRIDGE_GAP"
        }
        check(tellySet.airborne > 0) { "Telly as the option never jumped" }

        run(
            "item replace entity $playerName armor.legs with " +
                "minecraft:leather_leggings[enchantments={\"minecraft:swift_sneak\":3}]",
        )
        val swiftSneak = cross(safe, Vec3(1.5, y + 1.0, 40.5), Vec3(14.5, y + 1.0, 40.5), "Swift Sneak")
        check(swiftSneak.sneakShare > SNEAKED) { "Swift Sneak sneaked only ${swiftSneak.sneakShare} of the time" }
        check(swiftSneak.blocks == 10) { "Swift Sneak placed ${swiftSneak.blocks} blocks for a gap of 10" }
        run("item replace entity $playerName armor.legs with minecraft:air")

        if (anticheats.isEmpty()) {
            crossRefused(safe, placements, Vec3(1.5, y + 1.0, 30.5), Vec3(20.5, y + 1.0, 30.5))
            fallRefused(risky, placements, Vec3(1.5, y + 1.0, 50.5), Vec3(20.5, y + 1.0, 50.5))
        }
    } finally {
        Refusals.reset()
        run("effect clear $playerName minecraft:saturation")
        run("item replace entity $playerName armor.legs with minecraft:air")
        safe.stop(context)
        risky.stop(context)
        godbridging.stop(context)
        tellying.stop(context)
    }
}

/**
 * @agent claude-opus-5-5
 */
public class WalkBridgeGameTest : ServerGameTest(walkBridge)

/**
 * Walks from [start] to [goal] across the gap, measured from the first block placed to the last.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun GameTestScope.cross(
    walker: TestWalker,
    placements: Placements,
    start: Vec3,
    goal: Vec3,
    method: String,
): Crossed {
    give("minecraft:cobblestone", 64)
    moveTo(start)
    placements.clear()
    placements.sentRotation = walker::sentRotation
    val since = server.console.size
    val back = Mth.wrapDegrees(goal.subtract(start).toAgent().yRot + 180f)
    val samples = ArrayList<Sample>()
    unhurt("Bridging with $method") {
        walker.walk(
            context = context,
            goal = goal,
            ticks = 1200,
            title = "Bridging with $method",
            failure = "Did not bridge with $method",
            acting = { walker.isActing },
        ) { player ->
            samples += Sample(
                tick = player.tickCount,
                sneaks = player.isShiftKeyDown,
                xRot = player.xRot,
                yRotOff = Mth.wrapDegrees(player.yRot - back),
                onGround = player.onGround(),
            )
        }
    }
    check(placements.isNotEmpty()) { "Crossed without placing a block with $method" }
    val crossed = buildCrossed(placements, samples)
    logBridge(method, crossed, since)
    check(crossed.throughBlocks == 0) { "$method clicked ${crossed.throughBlocks} blocks through another block" }
    return crossed
}

private fun buildCrossed(placements: Placements, samples: List<Sample>): Crossed {
    val first = placements.first()
    val last = placements.last()
    val across = samples.filter { it.tick in first..last }.ifEmpty { samples }
    return Crossed(
        blocks = placements.size,
        blocksPerSecond = if (last > first) (placements.size - 1) * 20.0 / (last - first) else 0.0,
        lowestXRot = across.minOf { it.xRot },
        sneakShare = across.count { it.sneaks }.toDouble() / across.size,
        yRotOff = across.map { abs(it.yRotOff) }.average().toFloat(),
        airborne = across.count { !it.onGround },
        throughBlocks = placements.throughBlocks.get() + Refusals.throughBlocks.getAndSet(0),
    )
}

private fun GameTestScope.logBridge(method: String, crossed: Crossed, since: Int) {
    val flags = server.console.drop(since).filter { it.anticheat != null }
    flags.forEach { logger.warn("FLAG {}: {}", method, it) }
    logger.info(
        "BRIDGE {}: {} blocks, {} blocks/s, view up to {} degrees, sneaked {}, {} degrees off straight back, " +
            "{} clicked through blocks, {} anticheat flags",
        method,
        crossed.blocks,
        "%.2f".format(Locale.ROOT, crossed.blocksPerSecond),
        crossed.lowestXRot,
        "%.2f".format(Locale.ROOT, crossed.sneakShare),
        crossed.yRotOff,
        crossed.throughBlocks,
        flags.size,
    )
}

/**
 * Walks from [start] to [goal] across a long gap whose first block the server refuses twice: Ninja falls back to
 * placing each floor standing at the edge, which sneaks, and the bridge is still crossed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun GameTestScope.crossRefused(walker: TestWalker, placements: Placements, start: Vec3, goal: Vec3) {
    give("minecraft:cobblestone", 64)
    moveTo(start)
    placements.clear()
    Refusals.refuse(BlockPos.containing(start).offset(2, -1, 0), 2)
    val samples = ArrayList<Sample>()
    unhurt("Bridging past refused blocks") {
        walker.walking(context, goal) {
            await(context, 1200, "Did not bridge past refused blocks to $goal") {
                context.fromClient { mc ->
                    val player = checkNotNull(mc.player)
                    samples += Sample(
                        tick = player.tickCount,
                        sneaks = player.isShiftKeyDown,
                        xRot = player.xRot,
                        yRotOff = 0f,
                        onGround = player.onGround(),
                    )
                    player.position().arrivedAt(goal, GOAL_RADIUS)
                }
            }
        }
    }
    check(placements.rejected.size == 2) { "The server refused ${placements.rejected.size} blocks, not 2" }
    val edge = samples.filter { it.tick in placements.rejected[1]..placements.last() }
    val sneakShare = edge.count { it.sneaks }.toDouble() / maxOf(1, edge.size)
    logger.info("BRIDGE refused: {} refusals, then sneaked {} at the edge", placements.rejected.size, sneakShare)
    check(sneakShare > EDGE_SNEAKED) { "After two refusals the floors were placed sneaking only $sneakShare" }
}

/**
 * Godbridges from [start] to [goal] while the server refuses the first block once. A godbridge already stands on
 * that block when the refusal comes, so the player falls onto the floor below, where the walk gives the bridge up
 * at once and finds its way up and across from there.
 *
 * @agent claude-opus-5-5
 */
private fun GameTestScope.fallRefused(walker: TestWalker, placements: Placements, start: Vec3, goal: Vec3) {
    give("minecraft:cobblestone", 64)
    moveTo(start)
    placements.clear()
    Refusals.refuse(BlockPos.containing(start).offset(2, -1, 0), 1)
    var lowest = start.y
    unhurt("Falling off a refused godbridge") {
        walker.walking(context, goal) {
            await(context, 1200, "Did not get across after falling to $goal") {
                context.fromClient { mc ->
                    val player = checkNotNull(mc.player)
                    lowest = minOf(lowest, player.y)
                    player.position().arrivedAt(goal, GOAL_RADIUS)
                }
            }
        }
    }
    logger.info("BRIDGE fell: {} refusals, down to {}, stuck at {}", placements.rejected.size, lowest, placements.stuck)
    check(placements.rejected.size == 1) { "The server refused ${placements.rejected.size} blocks, not 1" }
    check(lowest >= start.y - 1 || placements.stuck.isNotEmpty()) { "Fell to $lowest without giving the bridge up" }
}
