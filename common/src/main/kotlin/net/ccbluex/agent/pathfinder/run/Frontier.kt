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
package net.ccbluex.agent.pathfinder.run

/**
 * Flat primitive storage for one [Beam] sweep: active parents, candidate children, and per-tick history layers used
 * to reconstruct a winning [Run].
 *
 * @agent gemini-4-neon
 */
internal class Frontier(width: Int, start: Runner) {

    class Layer(
        val parent: IntArray,
        val heading: FloatArray,
        val side: ByteArray,
        val flags: ByteArray,
    )

    class Slice(width: Int, start: Runner) {
        val runners = Array(width) { start.copy() }
        val place = IntArray(width)
        val heading = FloatArray(width)
        val side = IntArray(width)
    }

    class Children(capacity: Int) {
        var size = 0
        var parent = IntArray(capacity)
        var heading = FloatArray(capacity)
        var side = ByteArray(capacity)
        var flags = ByteArray(capacity)
        var place = IntArray(capacity)
        var left = FloatArray(capacity)
        var phase = LongArray(capacity)
        var fine = LongArray(capacity)
        var area = LongArray(capacity)

        fun ensureExtra() {
            if (size < parent.size) return
            val next = parent.size * 2
            parent = parent.copyOf(next)
            heading = heading.copyOf(next)
            side = side.copyOf(next)
            flags = flags.copyOf(next)
            place = place.copyOf(next)
            left = left.copyOf(next)
            phase = phase.copyOf(next)
            fine = fine.copyOf(next)
            area = area.copyOf(next)
        }
    }

    var curr = Slice(width, start)
        private set
    private var next = Slice(width, start)

    val children = Children(width * INITIAL_CHILDREN_FACTOR)
    val layers = ArrayList<Layer>()

    fun swap() {
        val prev = curr
        curr = next
        next = prev
    }

    fun advance(selected: IntArray, nextCount: Int) {
        val parents = IntArray(nextCount)
        val headings = FloatArray(nextCount)
        val sides = ByteArray(nextCount)
        val stepFlags = ByteArray(nextCount)
        for (j in 0 until nextCount) {
            val idx = selected[j]
            val parent = children.parent[idx]
            val heading = children.heading[idx]
            val side = children.side[idx].toInt()
            val flags = children.flags[idx].toInt()
            val runner = next.runners[j]
            runner.copyFrom(curr.runners[parent])
            runner.step(heading, isForward = (flags and 1) != 0, side = side, jump = (flags and 2) != 0)
            parents[j] = parent
            headings[j] = heading
            sides[j] = side.toByte()
            stepFlags[j] = flags.toByte()
            next.place[j] = children.place[idx]
            next.heading[j] = heading
            next.side[j] = if (side != 0) side else curr.side[parent]
        }
        layers.add(Layer(parents, headings, sides, stepFlags))
        swap()
    }

    private companion object {
        const val INITIAL_CHILDREN_FACTOR = 12
    }
}
