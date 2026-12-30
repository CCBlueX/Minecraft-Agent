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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * Flat primitive storage for one [Beam] sweep: active parents, candidate children, and per-tick history layers used
 * to reconstruct a winning [Run]. Step flags and side are packed together into one byte via [packStep].
 *
 * @agent gemini-4-neon
 */
internal class Frontier(width: Int, start: Runner) {

    class Layer(
        val parent: IntArray,
        val heading: FloatArray,
        val step: ByteArray,
    )

    class Slice(width: Int, start: Runner) {
        val runners = Array(width) { start.copy() }
        val place = IntArray(width)
        val heading = FloatArray(width)
        val side = IntArray(width)
        val firstOuter = IntArray(width)
    }

    class Children(capacity: Int) {
        var size = 0
        var parent = IntArray(capacity)
        var heading = FloatArray(capacity)
        var step = ByteArray(capacity)
        var place = IntArray(capacity)
        var firstOuter = IntArray(capacity)
        var left = FloatArray(capacity)
        var onGround = BooleanArray(capacity)
        var phase = LongArray(capacity)
        var fine = LongArray(capacity)
        var area = LongArray(capacity)

        fun ensureExtra() {
            if (size < parent.size) return
            val next = parent.size * 2
            parent = parent.copyOf(next)
            heading = heading.copyOf(next)
            step = step.copyOf(next)
            place = place.copyOf(next)
            firstOuter = firstOuter.copyOf(next)
            left = left.copyOf(next)
            onGround = onGround.copyOf(next)
            phase = phase.copyOf(next)
            fine = fine.copyOf(next)
            area = area.copyOf(next)
        }

        fun record(
            parent: Int,
            heading: Float,
            step: Byte,
            place: Int,
            firstOuter: Int,
            left: Float,
            motion: PlayerMotion,
        ) {
            ensureExtra()
            val idx = size++
            this.parent[idx] = parent
            this.heading[idx] = heading
            this.step[idx] = step
            this.place[idx] = place
            this.firstOuter[idx] = firstOuter
            this.left[idx] = left
            this.onGround[idx] = motion.onGround
            phase[idx] = phaseKey(motion, firstOuter)
            fine[idx] = fineKey(motion)
            area[idx] = areaKey(motion)
        }

        private fun phaseKey(motion: PlayerMotion, firstOuter: Int): Long {
            var h = HASH_SEED
            h = mix(h, Mth.floor(motion.deltaY * 6.0))
            h = mix(h, Mth.floor(motion.y))
            val state = (if (motion.onGround) 1 else 0) or
                (if (motion.isInWater) 2 else 0) or
                (if (firstOuter > 0) 4 else 0)
            return mix(h, state)
        }

        private fun fineKey(motion: PlayerMotion): Long {
            var h = HASH_SEED
            h = mix(h, Mth.floor(motion.x * 10.0))
            h = mix(h, Mth.floor(motion.z * 10.0))
            h = mix(h, Mth.floor(motion.y * 50.0))
            h = mix(h, Mth.floor(motion.deltaX * 33.0))
            h = mix(h, Mth.floor(motion.deltaZ * 33.0))
            h = mix(h, Mth.floor(motion.deltaY * 100.0))
            val flags = (if (motion.onGround) 4 else 0) + (if (motion.isSprinting) 2 else 0) +
                (if (motion.isInWater) 1 else 0)
            return mix(h, flags)
        }

        private fun areaKey(motion: PlayerMotion): Long =
            (Mth.floor(motion.x).toLong() shl 32) or (Mth.floor(motion.z).toLong() and 0xFFFFFFFFL)

        private fun mix(hash: Long, value: Int): Long {
            val mixed = (hash xor value.toLong()) * HASH_MULT
            return mixed xor (mixed ushr 27)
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
        val steps = ByteArray(nextCount)
        for (j in 0 until nextCount) {
            val idx = selected[j]
            val parent = children.parent[idx]
            val heading = children.heading[idx]
            val step = children.step[idx]
            val side = unpackSide(step)
            val runner = next.runners[j]
            runner.copyFrom(curr.runners[parent])
            runner.step(
                heading = heading,
                isForward = unpackForward(step),
                side = side,
                jump = unpackJump(step),
                sneak = unpackSneak(step),
            )
            parents[j] = parent
            headings[j] = heading
            steps[j] = step
            next.place[j] = children.place[idx]
            next.heading[j] = heading
            next.side[j] = if (side != 0) side else curr.side[parent]
            next.firstOuter[j] = children.firstOuter[idx]
        }
        layers.add(Layer(parents, headings, steps))
        swap()
    }

    companion object {
        private const val INITIAL_CHILDREN_FACTOR = 12
        private const val HASH_SEED = -0x61c8864680b583ebL
        private const val HASH_MULT = -0x40a7b892e31b1a47L

        fun packStep(isForward: Boolean, side: Int, jump: Boolean, sneak: Boolean = false): Byte {
            val flags = (if (isForward) 1 else 0) or (if (jump) 2 else 0) or (if (sneak) 16 else 0)
            return (flags or ((side + 1) shl 2)).toByte()
        }

        fun unpackForward(step: Byte): Boolean = (step.toInt() and 1) != 0

        fun unpackJump(step: Byte): Boolean = (step.toInt() and 2) != 0

        fun unpackSide(step: Byte): Int = ((step.toInt() ushr 2) and 3) - 1

        fun unpackSneak(step: Byte): Boolean = (step.toInt() and 16) != 0
    }
}
