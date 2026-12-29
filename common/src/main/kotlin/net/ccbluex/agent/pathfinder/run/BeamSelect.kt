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

/**
 * Phase-bucketed hybrid beam selection for [Beam]: retains the guide anchor, takes a global top fraction by remaining
 * score, and allocates the remaining width fairly across vertical/motion phase buckets after fine-state thinning.
 *
 * @agent gemini-4-neon
 */
internal class BeamSelect(private val maxWidth: Int) {

    private val phases = Long2ObjectOpenHashMap<IntArrayList>()
    private val phaseLists = ArrayList<IntArrayList>()
    private val seenFine = LongOpenHashSet(maxWidth * 4)
    private val areaCounts = Long2IntOpenHashMap(maxWidth * 2)
    private val pickedSet = LongOpenHashSet(maxWidth * 2)
    val selected = IntArray(maxWidth)

    fun select(children: Frontier.Children, anchorChild: Int, activeWidth: Int): Int {
        val count = children.size
        if (count == 0) return 0
        var bestLeft = Float.MAX_VALUE
        for (i in 0 until count) {
            val left = children.left[i]
            if (left < bestLeft) bestLeft = left
        }
        val bucketCount = groupPhases(children, count, bestLeft)
        val startPicked = if (anchorChild >= 0) {
            selected[0] = anchorChild
            1
        } else {
            0
        }
        if (bucketCount == 0) return startPicked
        val order = IntArray(bucketCount) { it }
        val sizes = IntArray(bucketCount)
        val bucketBest = FloatArray(bucketCount)
        for (b in 0 until bucketCount) {
            val list = phaseLists[b]
            thinPhase(children, list)
            sizes[b] = list.size
            bucketBest[b] = if (list.isEmpty) Float.MAX_VALUE else children.left[list.getInt(0)]
        }
        IntArrays.quickSort(order, 0, bucketCount, IntComparator { a, b -> bucketBest[a].compareTo(bucketBest[b]) })
        return pickHybrid(
            children = children,
            order = order,
            sizes = sizes,
            anchorChild = anchorChild,
            startPicked = startPicked,
            activeWidth = activeWidth,
        )
    }

    private fun pickHybrid(
        children: Frontier.Children,
        order: IntArray,
        sizes: IntArray,
        anchorChild: Int,
        startPicked: Int,
        activeWidth: Int,
    ): Int {
        pickedSet.clear()
        var picked = startPicked
        if (anchorChild >= 0) pickedSet.add(anchorChild.toLong())
        val topTarget = startPicked + (activeWidth - startPicked) * GLOBAL_SHARE_NUM / GLOBAL_SHARE_DEN
        picked = pickBestGlobal(children, order, picked, topTarget)
        val remaining = activeWidth - picked
        if (remaining <= 0) return picked
        val share = fairShare(sizes, remaining)
        for (k in order.indices) {
            val list = phaseLists[order[k]]
            var taken = 0
            for (i in 0 until list.size) {
                val idx = list.getInt(i)
                if (!pickedSet.add(idx.toLong())) continue
                selected[picked++] = idx
                if (picked >= activeWidth) return picked
                if (++taken >= share) break
            }
        }
        return picked
    }

    private fun pickBestGlobal(
        children: Frontier.Children,
        order: IntArray,
        startPicked: Int,
        target: Int,
    ): Int {
        val pool = IntArrayList(maxWidth * 2)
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

    private fun groupPhases(children: Frontier.Children, count: Int, bestLeft: Float): Int {
        val airCeiling = bestLeft + WINDOW
        val groundCeiling = bestLeft + GROUND_WINDOW
        phases.clear()
        var used = 0
        for (i in 0 until count) {
            val ceiling = if (children.onGround[i]) groundCeiling else airCeiling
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

    private fun thinPhase(children: Frontier.Children, list: IntArrayList) {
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
        const val WINDOW = 8f
        const val GROUND_WINDOW = 12f
        const val PER_AREA = 32
        const val GLOBAL_SHARE_NUM = 2
        const val GLOBAL_SHARE_DEN = 5
    }
}
