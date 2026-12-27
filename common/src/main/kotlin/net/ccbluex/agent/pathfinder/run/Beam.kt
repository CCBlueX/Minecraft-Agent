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

import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.ints.IntArrays
import it.unimi.dsi.fastutil.ints.IntComparator
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import java.util.SplittableRandom

/**
 * Tick-by-tick narrow-tube beam search around a known [guide] run, tightening curves, jump timing, drops and
 * low-ceiling hops within the same movement and turn limits as [Course.start].
 *
 * @agent gemini-4-neon
 */
internal class Beam(
    private val course: Course,
    private val guide: Run,
    private val random: SplittableRandom,
    private val width: Int = DEFAULT_WIDTH,
    tubeWidth: Double = TUBE_WIDTH,
    tubeHeight: Double = TUBE_HEIGHT,
) {

    private val lane = Lane(guide, tubeWidth, tubeHeight)
    private val limit = guide.ticks.size - 1
    private val prefersStrafe = course.start.prefersStrafe
    private val guideTicks = guide.ticks
    private val scratch = course.start.copy()

    private val frontier = Frontier(width, course.start)
    private val children = frontier.children
    private var currCount = if (limit > 0) 1 else 0
    private var anchorParent = 0
    private var anchorChild = -1
    private var tick = 0

    private val phases = Long2ObjectOpenHashMap<IntArrayList>()
    private val phaseLists = ArrayList<IntArrayList>()
    private val seenFine = LongOpenHashSet(width * 4)
    private val areaCounts = Long2IntOpenHashMap(width * 2)
    private val pickedSet = LongOpenHashSet(width * 2)
    private val selected = IntArray(width)

    /**
     * The shorter run found, or null if none beat [guide].
     */
    var run: Run? = null
        private set

    init {
        if (currCount > 0) {
            frontier.curr.heading[0] = lane.heading(0)
            frontier.curr.side[0] = if (prefersStrafe) 1 else 0
        }
    }

    /**
     * Advances by one tick; false once a shorter run is found or no tick remains that could beat [guide].
     */
    fun advance(): Boolean {
        if (run != null || currCount == 0 || tick >= limit) return false
        children.size = 0
        val finishIndex = expandTick()
        if (finishIndex >= 0) {
            run = buildRun(finishIndex)
            return false
        }
        val nextCount = select()
        if (nextCount == 0) {
            currCount = 0
            return false
        }
        frontier.advance(selected, nextCount)
        currCount = nextCount
        tick++
        return tick < limit
    }

    private fun expandTick(): Int {
        anchorChild = -1
        for (parent in 0 until currCount) {
            val found = expandParent(parent)
            if (found >= 0) return found
        }
        return -1
    }

    private fun expandParent(parent: Int): Int {
        val curr = frontier.curr
        val runner = curr.runners[parent]
        val place = curr.place[parent]
        val onGround = runner.motion.onGround
        val ahead = lane.heading(place)
        val count = when {
            tick == 0 -> START_CHILDREN
            onGround -> GROUND_CHILDREN
            else -> AIR_CHILDREN
        }
        val nearGoal = place >= lane.lastTick - GOAL_WINDOW
        val baseSide = curr.side[parent]
        if (tryGuide(parent, place)) return children.size - 1
        val goalHeading = if (nearGoal) course.goalHeading(runner.motion) else ahead
        val canJump = onGround || runner.motion.isOnClimbable
        if (!onGround &&
            tryStep(parent = parent, heading = curr.heading[parent], isForward = false, side = 0, jump = false)
        ) {
            return children.size - 1
        }
        for (i in 0 until count) {
            val heading = sampleHeading(i, curr.heading[parent], ahead, goalHeading)
            val side = sampleSide(i, baseSide, onGround)
            val done = tryStep(parent = parent, heading = heading, isForward = true, side = side, jump = false) ||
                canJump && tryStep(parent = parent, heading = heading, isForward = true, side = 0, jump = true)
            if (done) return children.size - 1
        }
        return -1
    }

    private fun tryGuide(parent: Int, place: Int): Boolean {
        val isAnchor = parent == anchorParent && tick < guideTicks.size
        val index = if (isAnchor) tick else place
        if (index >= guideTicks.size) return false
        val gt = guideTicks[index]
        val heading = gt.yRot - gt.strafe * 45f
        return if (isAnchor) {
            tryAnchorStep(parent, heading, gt)
        } else {
            tryStep(parent = parent, heading = heading, isForward = gt.isForward, side = gt.strafe, jump = gt.isJumping)
        }
    }

    private fun tryAnchorStep(parent: Int, heading: Float, gt: Tick): Boolean {
        val flags = stepAndFlags(
            parent = parent, heading = heading, isForward = gt.isForward, side = gt.strafe, jump = gt.isJumping,
        )
        val motion = scratch.motion
        if (course.isSafe(motion) && course.isAtGoal(motion) && course.canStop(motion)) {
            children.record(
                parent = parent, heading = heading, side = gt.strafe, flags = flags,
                place = lane.lastTick, left = 0f, motion = motion,
            )
            return true
        }
        val nextPlace = minOf(tick + 1, lane.lastTick)
        children.record(
            parent = parent, heading = heading, side = gt.strafe, flags = flags,
            place = nextPlace, left = lane.left(motion, nextPlace), motion = motion,
        )
        anchorChild = children.size - 1
        return false
    }

    private fun sampleHeading(index: Int, current: Float, ahead: Float, goalHeading: Float): Float = when {
        index == 0 -> current
        index == 1 -> ahead
        index == 2 && goalHeading != ahead -> goalHeading
        index == 2 -> current
        tick == 0 -> ahead + random.spread(180f)
        else -> when (random.nextInt(10)) {
            0, 1 -> current + random.spread(4f)
            2, 3 -> current + random.spread(12f)
            4, 5 -> current + random.spread(28f)
            6 -> ahead + random.spread(14f)
            7 -> ahead + random.spread(45f)
            8 -> current + random.spread(65f)
            else -> ahead + random.spread(120f)
        }
    }

    private fun sampleSide(index: Int, baseSide: Int, onGround: Boolean): Int = when {
        !prefersStrafe -> if (index % 4 == 3) 1 else 0
        tick == 0 -> if (index % 2 == 0) 1 else -1
        index == 2 -> -baseSide
        !onGround && index >= 4 && random.nextInt(8) == 0 -> -baseSide
        else -> baseSide
    }

    private fun stepAndFlags(parent: Int, heading: Float, isForward: Boolean, side: Int, jump: Boolean): Int {
        scratch.copyFrom(frontier.curr.runners[parent])
        scratch.step(heading, isForward, side, jump)
        return (if (isForward) 1 else 0) or (if (jump) 2 else 0)
    }

    private fun tryStep(parent: Int, heading: Float, isForward: Boolean, side: Int, jump: Boolean): Boolean {
        val flags = stepAndFlags(parent = parent, heading = heading, isForward = isForward, side = side, jump = jump)
        val motion = scratch.motion
        if (!course.isSafe(motion)) return false
        if (course.isAtGoal(motion) && course.canStop(motion)) {
            children.record(
                parent = parent, heading = heading, side = side, flags = flags,
                place = lane.lastTick, left = 0f, motion = motion,
            )
            return true
        }
        val place = lane.place(motion, frontier.curr.place[parent], ticks = 1) ?: return false
        val laneLeft = lane.left(motion, place)
        val left = if (place >= lane.lastTick - GOAL_SCORE_WINDOW) {
            minOf(laneLeft, course.goalLeft(motion))
        } else {
            laneLeft
        }
        children.record(
            parent = parent, heading = heading, side = side, flags = flags,
            place = place, left = left, motion = motion,
        )
        return false
    }

    private fun select(): Int {
        val count = children.size
        if (count == 0) return 0
        var bestLeft = Float.MAX_VALUE
        for (i in 0 until count) {
            val left = children.left[i]
            if (left < bestLeft) bestLeft = left
        }
        val bucketCount = groupPhases(count, bestLeft + WINDOW)
        var picked = 0
        if (anchorChild >= 0) {
            selected[picked++] = anchorChild
            anchorParent = 0
        } else {
            anchorParent = -1
        }
        if (bucketCount == 0) return picked
        val order = IntArray(bucketCount) { it }
        val sizes = IntArray(bucketCount)
        val bucketBest = FloatArray(bucketCount)
        for (b in 0 until bucketCount) {
            val list = phaseLists[b]
            thinPhase(list)
            sizes[b] = list.size
            bucketBest[b] = if (list.isEmpty) Float.MAX_VALUE else children.left[list.getInt(0)]
        }
        IntArrays.quickSort(order, 0, bucketCount, IntComparator { a, b -> bucketBest[a].compareTo(bucketBest[b]) })
        return pickHybrid(order, sizes, picked)
    }

    private fun pickHybrid(order: IntArray, sizes: IntArray, startPicked: Int): Int {
        pickedSet.clear()
        var picked = startPicked
        if (anchorChild >= 0) pickedSet.add(anchorChild.toLong())
        val topTarget = startPicked + (width - startPicked) * GLOBAL_SHARE_NUM / GLOBAL_SHARE_DEN
        picked = pickBestGlobal(order, picked, topTarget)
        val remaining = width - picked
        if (remaining <= 0) return picked
        val share = fairShare(sizes, remaining)
        for (k in order.indices) {
            val list = phaseLists[order[k]]
            var taken = 0
            for (i in 0 until list.size) {
                val idx = list.getInt(i)
                if (!pickedSet.add(idx.toLong())) continue
                selected[picked++] = idx
                if (picked >= width) return picked
                if (++taken >= share) break
            }
        }
        return picked
    }

    private fun pickBestGlobal(order: IntArray, startPicked: Int, target: Int): Int {
        val pool = IntArrayList(width * 2)
        for (k in order.indices) {
            val list = phaseLists[order[k]]
            val take = minOf(list.size, target - startPicked)
            for (i in 0 until take) pool.add(list.getInt(i))
        }
        val raw = pool.elements()
        val left = children.left
        IntArrays.quickSort(raw, 0, pool.size, IntComparator { a, b -> left[a].compareTo(left[b]) })
        var picked = startPicked
        for (i in 0 until pool.size) {
            val idx = raw[i]
            if (!pickedSet.add(idx.toLong())) continue
            selected[picked++] = idx
            if (picked >= target) break
        }
        return picked
    }

    private fun groupPhases(count: Int, ceiling: Float): Int {
        phases.clear()
        var used = 0
        for (i in 0 until count) {
            if (children.left[i] > ceiling) continue
            val key = children.phase[i]
            var list = phases.get(key)
            if (list == null) {
                list = if (used < phaseLists.size) {
                    phaseLists[used].also { it.clear() }
                } else {
                    IntArrayList().also { phaseLists.add(it) }
                }
                used++
                phases.put(key, list)
            }
            list.add(i)
        }
        return used
    }

    private fun thinPhase(list: IntArrayList) {
        val n = list.size
        if (n <= 1) return
        val raw = list.elements()
        val left = children.left
        IntArrays.quickSort(raw, 0, n, IntComparator { a, b -> left[a].compareTo(left[b]) })
        seenFine.clear()
        areaCounts.clear()
        var kept = 0
        for (i in 0 until n) {
            val idx = raw[i]
            if (seenFine.add(children.fine[idx]) && areaCounts.addTo(children.area[idx], 1) < PER_AREA) {
                raw[kept++] = idx
            }
        }
        list.size(kept)
    }

    private fun buildRun(finishIdx: Int): Run {
        val layers = frontier.layers
        val total = layers.size + 1
        val headings = FloatArray(total)
        val sides = ByteArray(total)
        val stepFlags = ByteArray(total)
        headings[total - 1] = children.heading[finishIdx]
        sides[total - 1] = children.side[finishIdx]
        stepFlags[total - 1] = children.flags[finishIdx]
        var node = children.parent[finishIdx]
        for (t in layers.lastIndex downTo 0) {
            val layer = layers[t]
            headings[t] = layer.heading[node]
            sides[t] = layer.side[node]
            stepFlags[t] = layer.flags[node]
            node = layer.parent[node]
        }
        scratch.copyFrom(course.start)
        val list = ArrayList<Tick>(total)
        for (t in 0 until total) {
            val flags = stepFlags[t].toInt()
            val isForward = (flags and 1) != 0
            val jump = (flags and 2) != 0
            scratch.step(headings[t], isForward, sides[t].toInt(), jump)
            list.add(Tick(scratch.yRot, isForward, scratch.strafe, scratch.isJumping, scratch.motion.position))
        }
        return Run.fromTicks(course.start.motion.position, list)
    }

    private fun fairShare(sizes: IntArray, total: Int): Int {
        sizes.sort()
        var left = total
        for (i in sizes.indices) {
            val share = left / (sizes.size - i)
            if (sizes[i] > share) return maxOf(share, 1)
            left -= sizes[i]
        }
        return Int.MAX_VALUE
    }

    private companion object {
        const val DEFAULT_WIDTH = 500
        const val START_CHILDREN = 96
        const val AIR_CHILDREN = 6
        const val GROUND_CHILDREN = 14
        const val TUBE_WIDTH = 3.2
        const val TUBE_HEIGHT = 2.4
        const val WINDOW = 8f
        const val PER_AREA = 32
        const val GOAL_WINDOW = 24
        const val GOAL_SCORE_WINDOW = 12
        const val GLOBAL_SHARE_NUM = 2
        const val GLOBAL_SHARE_DEN = 5
    }
}
