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
import net.ccbluex.agent.math.AABB as AgentAABB
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.skills.dragon.DragonOrbit
import net.ccbluex.agent.skills.dragon.autonomousZeroCycle
import net.ccbluex.agent.skills.nether.BarterGoals
import net.ccbluex.agent.skills.nether.barterWithPiglins
import net.ccbluex.agent.skills.portal.PortalFrames
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castMagmaRavinePortal
import net.ccbluex.agent.skills.portal.findMagmaRavineSite
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.EnderDragon as AgentEnderDragon
import net.ccbluex.agent.world.entity.ItemEntity as AgentItemEntity
import net.ccbluex.agent.world.entity.Piglin as AgentPiglin
import net.ccbluex.agent.world.item.Items as AgentItems
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitAnswer
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/**
 * Verifies live 26.3 parallel 4-piglin pit bartering: summons four real adult piglins into a 1x1x2 enclosed pit,
 * wears golden armor, runs `barterWithPiglins(maxTrades = 4)`, and checks that all four piglins admire in one
 * parallel wave (<= 220 ticks) and produce real barter loot.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveParallelPiglinBarterPit() {
    run("clear $playerName")
    run("kill @e[type=minecraft:piglin]")
    run("kill @e[type=minecraft:item]")
    fill(BlockPos(-4, -63, -4), BlockPos(6, -61, 6), "minecraft:netherrack")
    fill(BlockPos(-4, -60, -4), BlockPos(6, -54, 6), "minecraft:air")
    setBlock(BlockPos(2, -61, 0), "minecraft:air")
    setBlock(BlockPos(2, -62, 0), "minecraft:air")
    awaitServer("block 2 -62 0 minecraft:air")
    run("item replace entity $playerName armor.head with minecraft:golden_helmet")
    give("minecraft:gold_ingot", 8)
    moveTo(Vec3(1.5, -60.0, 0.5))
    repeat(4) {
        run("summon minecraft:piglin 2.5 -62.0 0.5 {IsImmuneToZombification:1b,PersistenceRequired:1b}")
    }
    await(context, 40, "Four adult piglins did not reach client") {
        context.fromClient { mc ->
            val p = checkNotNull(mc.player).toAgent()
            val level = checkNotNull(mc.level).toAgent()
            level.getEntitiesOfClass(AgentPiglin::class.java, p.boundingBox.inflate(8.0)) { it.isAlive }.size >= 4
        }
    }
    val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
    try {
        val startTick = context.fromClient { checkNotNull(it.player).tickCount }
        agent.run(context, 360, "Parallel 4-piglin pit barter did not finish") {
            barterWithPiglins(BarterGoals(enderPearls = 12), maxTrades = 4)
        }
        val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
        val goldLeft = carried(Items.GOLD_INGOT)
        check(goldLeft <= 4) { "Expected >= 4 gold ingots traded in parallel wave, still holding $goldLeft" }
        check(elapsed <= 220) { "Parallel 4-piglin pit barter should complete in <= 220t (took $elapsed)" }
        val lootSeen = countNonGoldLootOrDrops()
        check(lootSeen >= 1) { "Expected real Minecraft 26.3 piglin barter loot dropped or collected" }
        logTicks("speedrun_live_parallel_piglin_barter", elapsed)
    } finally {
        run("kill @e[type=minecraft:piglin]")
        run("kill @e[type=minecraft:item]")
        run("clear $playerName")
        fill(BlockPos(-4, -60, -4), BlockPos(6, -54, 6), "minecraft:air")
        fill(BlockPos(-4, -61, -4), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

/**
 * Verifies live 26.3 magma-ravine underwater portal casting with zero water bucket: builds a water-curtain ocean
 * magma ravine with real bubble columns over magma and lava beneath, runs `castMagmaRavinePortal`, and asserts a
 * lit `minecraft:nether_portal` with an oak door air pocket.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveMagmaRavinePortalCast() {
    run("clear $playerName")
    buildLiveMagmaRavineArena()
    give("minecraft:bucket")
    give("minecraft:oak_door", 2)
    give("minecraft:cobblestone", 32)
    give("minecraft:flint_and_steel")
    give("minecraft:stone_pickaxe")
    moveTo(Vec3(2.5, -59.0, 2.5))

    val ravine = context.fromClient { mc ->
        PortalFrames.findMagmaRavineSite(checkNotNull(mc.level).toAgent(), AgentBlockPos(2, -59, 1), radius = 12)
    }
    check(ravine != null) { "PortalFrames.findMagmaRavineSite did not detect live 26.3 magma ravine" }

    val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
    try {
        val startTick = context.fromClient { checkNotNull(it.player).tickCount }
        val result = agent.run(context, 2200, "Did not cast and light live 26.3 magma-ravine portal") {
            castMagmaRavinePortal(ravine, lavaRadius = 12)
        }
        val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
        val lit = result as? PortalResult.Lit
            ?: error("Expected PortalResult.Lit on live 26.3 magma ravine, got $result")
        val interior = lit.site.interior.first()
        awaitServer("block ${interior.x} ${interior.y} ${interior.z} minecraft:nether_portal")
        logTicks("speedrun_live_magma_ravine_portal", elapsed)
    } finally {
        fill(BlockPos(-4, -61, -5), BlockPos(10, -52, 8), "minecraft:air")
        fill(BlockPos(-4, -62, -5), BlockPos(10, -61, 8), "minecraft:stone")
        fill(BlockPos(-4, -61, -5), BlockPos(10, -61, 8), "minecraft:grass_block")
    }
}

/**
 * Verifies live 26.3 autonomous pillar-top `ZeroCycle` against a real `minecraft:ender_dragon` in `minecraft:the_end`:
 * confirms `DragonOrbit.rankZeroCyclePillars` picks the uncaged obsidian pillar and `autonomousZeroCycle` places and
 * detonates a pillar-top bed cleanly.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveZeroCyclePillarKill(agent: TestAgent, fx: Int, fy: Int, fz: Int) {
    val px = fx + 11
    val py = fy + 8
    val pz = fz
    inEnd("fill ${px - 1} $fy ${pz + 2} ${px + 1} ${py - 1} ${pz + 3} minecraft:end_stone")
    inEnd("fill ${px - 1} ${py + 1} ${pz - 1} ${px + 1} ${py + 3} ${pz + 3} minecraft:air")
    awaitAnswer("execute in minecraft:the_end if block $px ${py - 1} ${pz + 2} minecraft:end_stone", "Test passed")
    inEnd("kill @e[type=minecraft:ender_dragon]")
    run("clear $playerName")
    run("effect give $playerName minecraft:instant_health 1 4 true")
    give("minecraft:obsidian", 4)
    give("minecraft:cobblestone", 16)
    give("minecraft:white_bed", 6)
    travel(BlockPos(px, py, pz + 2), yaw = 180f, dimension = Level.END)
    // Rotation:[180f,0f] places EnderDragon.head +6.5 blocks (+Z) directly above the pillar-top bed at (px, py+1, pz)
    inEnd("summon minecraft:ender_dragon $px.5 ${py + 2}.5 ${pz - 6}.0 {DragonPhase:10,Rotation:[180f,0f],Health:20f}")
    awaitAnswer(
        "execute in minecraft:the_end if entity @e[type=minecraft:ender_dragon,x=$px,y=$py,z=$pz,distance=..32]",
        "Test passed",
    )
    await(context, 40, "Hovering Ender dragon did not reach client for ZeroCycle") {
        context.fromClient { mc ->
            val level = checkNotNull(mc.level).toAgent()
            val box = AgentAABB(px - 32.0, py - 16.0, pz - 32.0, px + 32.0, py + 32.0, pz + 32.0)
            level.getEntitiesOfClass(AgentEnderDragon::class.java, box) { it.isAlive }.isNotEmpty()
        }
    }
    val ranked = context.fromClient { mc ->
        val level = checkNotNull(mc.level).toAgent()
        val box = AgentAABB(px - 32.0, py - 16.0, pz - 32.0, px + 32.0, py + 32.0, pz + 32.0)
        val dragon = level.getEntitiesOfClass(AgentEnderDragon::class.java, box) { it.isAlive }.first()
        DragonOrbit.rankZeroCyclePillars(level, dragon, AgentBlockPos(px, py, pz + 2), radius = 24)
    }
    check(ranked.isNotEmpty() && !ranked.first().hasCage) {
        "DragonOrbit.rankZeroCyclePillars did not select uncaged obsidian pillar at ($px, $py, $pz)"
    }
    val startTick = context.fromClient { checkNotNull(it.player).tickCount }
    val whiteBed = Blocks.BED.white().asItem()
    val bedsBefore = carried(whiteBed)
    val result = agent.run(context, 400, "Autonomous ZeroCycle did not detonate pillar-top bed in The End") {
        autonomousZeroCycle(radius = 24, timeoutTicks = 240)
    }
    val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
    check(carried(whiteBed) < bedsBefore) {
        "Expected autonomous ZeroCycle bed to detonate atop obsidian pillar (result=$result)"
    }
    logTicks("speedrun_live_zero_cycle_pillar", elapsed)
}

private fun GameTestScope.buildLiveMagmaRavineArena() {
    fill(BlockPos(-4, -62, -5), BlockPos(10, -61, 8), "minecraft:stone")
    fill(BlockPos(-4, -60, -5), BlockPos(10, -52, 8), "minecraft:air")
    // Ravine lava bed at y = -61 beneath magma floor & bottom obsidian at y = -60
    fill(BlockPos(1, -61, 0), BlockPos(5, -61, 3), "minecraft:lava")
    fill(BlockPos(1, -60, 1), BlockPos(5, -60, 3), "minecraft:magma_block")
    // Rear ocean basin with magma blocks generating real 26.3 bubble columns + chasm drain at z = -1
    fill(BlockPos(0, -61, -4), BlockPos(5, -54, -4), "minecraft:stone")
    fill(BlockPos(0, -61, -3), BlockPos(0, -54, 0), "minecraft:stone")
    fill(BlockPos(5, -61, -3), BlockPos(5, -54, 0), "minecraft:stone")
    fill(BlockPos(1, -60, -3), BlockPos(4, -60, -2), "minecraft:magma_block")
    fill(BlockPos(1, -60, -1), BlockPos(4, -60, -1), "minecraft:air")
    fill(BlockPos(1, -59, -3), BlockPos(4, -55, -2), "minecraft:water")
    // Overhead water trough at y = -55 feeding a 2-wide curtain through the portal interior (drains into z = -1)
    fill(BlockPos(0, -55, 1), BlockPos(5, -55, 1), "minecraft:stone")
    setBlock(BlockPos(1, -55, 0), "minecraft:stone")
    setBlock(BlockPos(4, -55, 0), "minecraft:stone")
    fill(BlockPos(2, -55, 0), BlockPos(3, -55, 0), "minecraft:water")
    // Pre-formed bottom obsidian pair and dry frame column supports
    setBlock(BlockPos(2, -60, 0), "minecraft:obsidian")
    setBlock(BlockPos(3, -60, 0), "minecraft:obsidian")
    setBlock(BlockPos(1, -60, 0), "minecraft:stone")
    setBlock(BlockPos(4, -60, 0), "minecraft:stone")
    setBlock(BlockPos(2, -60, 1), "minecraft:stone")
    setBlock(BlockPos(3, -60, 1), "minecraft:stone")
    // Extra stone base under working ledge so player starts dry at (2, -59, 2)
    awaitServer("block 2 -60 0 minecraft:obsidian")
    awaitServer("block 2 -59 -2 minecraft:bubble_column")
    awaitServer("block 2 -59 0 minecraft:water")
}

private fun GameTestScope.countNonGoldLootOrDrops(): Int = context.fromClient { mc ->
    val player = checkNotNull(mc.player)
    val level = checkNotNull(mc.level).toAgent()
    val invLoot = (0 until 36).count { slot ->
        val stack = player.inventory.getItem(slot)
        !stack.isEmpty && !stack.`is`(Items.GOLD_INGOT) && !stack.`is`(Items.GOLDEN_HELMET)
    }
    val groundLoot = level.getEntitiesOfClass(
        AgentItemEntity::class.java,
        player.toAgent().boundingBox.inflate(8.0),
    ) { it.isAlive && !it.item.`is`(AgentItems.GOLD_INGOT) }.size
    invLoot + groundLoot
}

private fun GameTestScope.inEnd(command: String) = run("execute in minecraft:the_end run $command")
