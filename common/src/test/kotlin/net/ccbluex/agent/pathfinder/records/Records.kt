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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.walk.Jump
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.TagKey
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.DoubleBlockHalf
import java.lang.ref.Reference
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * Searches written down with every block state they need, each timed as the median of [runs]; with [measuresLive],
 * also the heap a finished one holds.
 *
 * @agent claude-opus-5-6
 */
internal class Records(private val runs: Int, private val measuresLive: Boolean = false) {

    private val shapes = Ids<List<Double>>().apply { of(emptyList()) }
    private val blocks = Ids<Block>()
    private val states = Ids<BlockState>().apply { of(TestWorld.AIR) }
    private val body = StringBuilder()
    val summary = StringBuilder()

    fun add(case: Case) {
        val finished = List(runs) { case.run() }.sortedBy { it.nanos }[runs / 2]
        line("case", case.name)
        describe(case.scene)
        line("start", case.start.line())
        line("goal", case.goal)
        case.walker.lines().forEach { line(it) }
        line("limit", case.maxVisitedNodes)
        result(case, finished)
        line("end")
    }

    fun write(file: Path) {
        file.parent.createDirectories()
        val head = StringBuilder("mechanics V26_4_1\n")
        val stateLines = ArrayList<String>()
        while (stateLines.size < states.size) {
            stateLines += describe(states[stateLines.size])
        }
        for (shape in shapes.all) {
            head.append("shape ${shape.size / 6}${shape.joinToString("") { " $it" }}\n")
        }
        blocks.all.forEach { head.append(describe(it)).append('\n') }
        stateLines.forEach { head.append(it).append('\n') }
        file.writeText(head.append(body).toString())
    }

    private fun line(vararg parts: Any) {
        body.append(parts.joinToString(" ")).append('\n')
    }

    private fun describe(scene: Scene) {
        line("box", scene.min.line(), scene.size.line())
        line("border", scene.known.minX, scene.known.minZ, scene.known.maxX, scene.known.maxZ)
        val cells = StringBuilder("cells")
        var count = 0
        var last = -1
        for (state in scene.states) {
            val id = states.of(state)
            if (id != last && count > 0) {
                cells.append(" $count*$last")
                count = 0
            }
            last = id
            count++
        }
        line(cells.append(" $count*$last"))
    }

    private fun result(case: Case, finished: Finished) {
        val outcome = finished.outcome
        val route = (outcome as? Outcome.Found)?.value
        val name = when (outcome) {
            is Outcome.Found -> if (outcome.value.canReach) "found" else "partial"
            Outcome.AlreadyThere -> "there"
            is Outcome.Failed -> if (outcome.failure == Failure.TOO_COMPLEX) "too_complex" else "no_path"
            Outcome.Searching -> error("${case.name} is still searching")
        }
        val end = route?.steps?.lastOrNull()?.to ?: BlockPos.containing(case.start)
        val polls = finished.search.search?.iterations ?: 0
        val micros = finished.nanos / 1000.0
        val cost = route?.cost ?: 0.0
        line("result", name, cost, polls, end.line(), micros, finished.allocatedBytes)
        val live = if (measuresLive) liveBytes(case).also { line("live", it) } else 0
        summary.append("${case.name} $name cost=$cost polls=$polls micros=$micros ")
            .append("allocated=${finished.allocatedBytes} live=$live\n")
        route?.steps?.forEach(::step)
    }

    private fun step(step: Step) {
        line(
            "step", step.move, step.to.line(), step.cost, step.breaks.size, step.places.size, step.opens.size,
            step.shift.bit, step.edge.bit, step.isUnderWater.bit,
            *listOfNotNull(step.jump?.let(::describe)).toTypedArray(),
        )
    }

    private fun describe(jump: Jump) = listOf(
        "jump", jump.runUp.line(), jump.takeoff, jump.jumps.bit, jump.airTicks, jump.margin, jump.hops, jump.aim.line(),
    ).joinToString(" ")

    private fun describe(block: Block) = listOf(
        "block", block.friction, block.speedFactor, block.jumpFactor, block.bounceRestitution,
        block.fallDistanceReduction, kinds(block),
    ).joinToString(" ")

    private fun describe(state: BlockState): String {
        val open = state.getOptionalValue(BlockStateProperties.OPEN)
        val toggled = if (open == null) state else state.setValue(BlockStateProperties.OPEN, !open)
        val flags = listOf(
            state.isAir, state.canBeReplaced(), state.requiresCorrectToolForDrops(), state.isSolidRender,
            state.canOcclude(), open == true,
            state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER, state.isMaxAge,
        )
        val fluid = state.fluidState
        return listOf(
            "state",
            blocks.of(state.block),
            shapes.of(state.getCollisionShape(EmptyBlockGetter, BlockPos.ZERO).toArray().toList()),
            states.of(toggled),
            flags.withIndex().sumOf { (bit, isSet) -> isSet.bit shl bit },
            fluid.type.ordinal, fluid.amount, fluid.isSource.bit,
            state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)?.ordinal ?: -1,
            state.getDestroySpeed(EmptyBlockGetter, BlockPos.ZERO),
        ).joinToString(" ")
    }

    private fun liveBytes(case: Case): Long {
        val before = usedHeap()
        val finished = case.run()
        val after = usedHeap()
        Reference.reachabilityFence(finished)
        return after - before
    }

    private fun usedHeap(): Long {
        repeat(3) { System.gc() }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    /**
     * Numbers for things in the order they first come up.
     *
     * @agent claude-opus-5-6
     */
    private class Ids<T : Any> {
        private val ids = HashMap<T, Int>()
        val all = ArrayList<T>()
        val size: Int get() = all.size

        operator fun get(id: Int): T = all[id]

        fun of(thing: T): Int = ids.getOrPut(thing) {
            all += thing
            all.lastIndex
        }
    }
}

private val CLIMBABLE = TagKey.of<Block>("climbable")
private val RESETS_FALLS = TagKey.of<Block>("fall_damage_resetting")

/**
 * The bits of the Rust enum `BlockKind`: the kinds of [BlockKind] in their order, then those Rust tells apart itself.
 *
 * @agent claude-opus-5-6
 */
private fun kinds(block: Block): Long {
    val own = block.kinds.sumOf { 1L shl it.ordinal }
    val name = block.id.removePrefix("minecraft:")
    val blocksFlow = block.`is`(BlockKind.DOOR) || name in setOf("ladder", "sugar_cane", "bubble_column")
    val more = listOf(
        block === Blocks.WATER,
        name == "ice" || name == "frosted_ice",
        block === Blocks.COBWEB,
        name == "honey_block",
        block === Blocks.POWDER_SNOW,
        name == "scaffolding",
        name == "bubble_column",
        block.`is`(CLIMBABLE),
        name == "honey_block",
        blocksFlow,
        block.`is`(RESETS_FALLS),
        name == "soul_sand",
        block === Blocks.MAGMA_BLOCK,
        block === Blocks.CAMPFIRE || block === Blocks.SOUL_CAMPFIRE,
        block === Blocks.WITHER_ROSE,
    )
    return more.withIndex().fold(own) { all, (index, isSet) ->
        if (isSet) all or (1L shl BlockKind.entries.size + index) else all
    }
}
