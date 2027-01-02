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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.night.climbOut
import net.ccbluex.agent.skills.night.shelter
import net.ccbluex.agent.skills.night.sleepThroughNight
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.phys.Vec3

/**
 * A survival agent with a bed at night places it, sleeps through to the morning and takes the bed along again: on
 * open ground, and on a staircase down one block wide, where it digs a room for the bed beside its feet and walls the
 * staircase off.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val sleeping: GameTestScope.() -> Unit = {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -4), BlockPos(6, -55, 4), "minecraft:air")
    give("minecraft:white_bed")
    run("gamerule minecraft:advance_time true")
    run("time set 18000")
    moveTo(Vec3(0.5, -60.0, 0.5))
    lateinit var agent: TestAgent
    context.onClient { agent = TestAgent(SURVIVAL_OPTIONS) }
    fun sleepAndTakeBack(): BlockPos {
        val bed = agent.run(context, 1200, "Did not sleep through the night") {
            sleepThroughNight(null, takeBack = true)
        }
        checkNotNull(bed) { "Did not lie down" }
        awaitServer("block ${bed.x} ${bed.y} ${bed.z} minecraft:air")
        val beds = context.fromClient { mc ->
            val inventory = checkNotNull(mc.player).inventory
            (0 until Inventory.INVENTORY_SIZE).count { inventory.getItem(it).`is`(ItemTags.BEDS) }
        }
        check(beds == 1) { "Carries $beds beds after the night, not the one it took back" }
        return BlockPos(bed.x, bed.y, bed.z)
    }
    try {
        sleepAndTakeBack()

        run("time set 18000")
        fill(BlockPos(-6, -63, -4), BlockPos(6, -55, 4), "minecraft:stone")
        fill(BlockPos(-1, -59, 0), BlockPos(-1, -58, 0), "minecraft:air")
        fill(BlockPos(0, -60, 0), BlockPos(0, -58, 0), "minecraft:air")
        fill(BlockPos(1, -61, 0), BlockPos(1, -59, 0), "minecraft:air")
        give("minecraft:stone_pickaxe")
        give("minecraft:cobblestone", 16)
        moveTo(Vec3(0.5, -60.0, 0.5))
        val bed = sleepAndTakeBack()
        check(bed.z != 0) { "Placed the bed at $bed in the staircase, not in a room beside it" }
        awaitServer("block 1 -60 0 minecraft:cobblestone")
        awaitServer("block -1 -59 0 minecraft:cobblestone")
    } finally {
        run("gamerule minecraft:advance_time false")
        run("time set day")
        run("tp $playerName 0.5 -60 3.5")
        fill(BlockPos(-6, -63, -4), BlockPos(6, -62, 4), "minecraft:dirt")
        fill(BlockPos(-6, -61, -4), BlockPos(6, -61, 4), "minecraft:grass_block")
        fill(BlockPos(-6, -60, -4), BlockPos(6, -55, 4), "minecraft:air")
    }
}

/**
 * A survival agent at night, standing off the middle of its block in grass on plain ground, digs in three blocks
 * deep, closes the hole over its head, and comes out of its wait once it is day; on ground it cannot dig, it pillars
 * up out of reach.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal val sheltering: GameTestScope.() -> Unit = {
    run("clear $playerName")
    fill(BlockPos(-4, -60, -4), BlockPos(4, -56, 4), "minecraft:air")
    run("time set 18000")
    fill(BlockPos(0, -60, 0), BlockPos(0, -60, 0), "minecraft:short_grass")
    run("tp $playerName 0.85 -60 0.5")
    awaitServer("entity @a[name=$playerName,x=0.85,y=-60,z=0.5,distance=..0.2]")
    lateinit var agent: TestAgent
    context.onClient { agent = TestAgent(SURVIVAL_OPTIONS) }
    try {
        check(agent.run(context, 600, "Did not dig in") { shelter() }) { "Found nowhere to dig in" }
        val (feet, roofed) = context.fromClient { mc ->
            val player = checkNotNull(mc.player)
            val head = player.blockPosition().above(2)
            player.blockY to player.level().getBlockState(head).isFaceSturdy(player.level(), head, Direction.DOWN)
        }
        check(feet <= -63) { "Stands at y $feet, not at the bottom of a hole" }
        check(roofed) { "The hole is open above the head" }
        run("time set day")
        agent.run(context, 200, "Kept waiting once it was day") { waitForMorning() }

        moveTo(Vec3(3.5, -60.0, 3.5))
        fill(BlockPos(-4, -63, -4), BlockPos(4, -62, 4), "minecraft:dirt")
        fill(BlockPos(-14, -61, -14), BlockPos(14, -61, 14), "minecraft:obsidian")
        fill(BlockPos(-4, -60, -4), BlockPos(4, -56, 4), "minecraft:air")
        give("minecraft:cobblestone", 16)
        run("time set 18000")
        moveTo(Vec3(0.5, -60.0, 0.5))
        check(agent.run(context, 600, "Did not pillar in") { shelter() }) {
            "Did not pillar in on ground it cannot dig"
        }
        val stands = context.fromClient { mc -> checkNotNull(mc.player).blockY }
        check(stands == -58) { "Stands at y $stands, not two blocks up" }
    } finally {
        run("time set day")
        run("tp $playerName 3.5 -60 3.5")
        fill(BlockPos(-4, -63, -4), BlockPos(4, -62, 4), "minecraft:dirt")
        fill(BlockPos(-14, -61, -14), BlockPos(14, -61, 14), "minecraft:grass_block")
        fill(BlockPos(-4, -60, -4), BlockPos(4, -55, 4), "minecraft:air")
    }
}

/**
 * A survival agent with nothing in its hands, respawned in a pocket under four blocks of stone, digs a staircase out
 * by hand within two minutes.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal val climbingOut: GameTestScope.() -> Unit = {
    run("clear $playerName")
    fill(BlockPos(-8, -60, -8), BlockPos(8, -57, 8), "minecraft:stone")
    fill(BlockPos(0, -60, 0), BlockPos(0, -59, 0), "minecraft:air")
    run("tp $playerName 0.5 -60 0.5")
    awaitServer("entity @a[name=$playerName,x=0.5,y=-60,z=0.5,distance=..0.2]")
    lateinit var agent: TestAgent
    context.onClient { agent = TestAgent(SURVIVAL_OPTIONS) }
    try {
        check(agent.run(context, 2400, "Did not reach the surface in two minutes") { climbOut() }) {
            "Gave up digging out"
        }
    } finally {
        run("tp $playerName 0.5 -60 10.5")
        fill(BlockPos(-8, -60, -8), BlockPos(8, -52, 8), "minecraft:air")
    }
}
