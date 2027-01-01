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
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.FarmOptions
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpFarm
import net.ccbluex.agent.skills.games.smp.TrapEscape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Round 3 live 26.4.1 client game-test verifications: real cobweb trap escape (water-bucket wash and shears/sword cut)
 * plus scalable bamboo and sugar-cane planting expansion onto adjacent fertile dirt and hydrated sand chunks.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveTrapEscapeAndFarmExpansion(agent: TestAgent) {
    verifyLiveCobwebEscape(agent)
    verifyLiveScalableFarmExpansion(agent)
}

private fun GameTestScope.verifyLiveCobwebEscape(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    val senses = liveNeutralSenses()

    // Part 1: Cobweb foot-trap cleared with water bucket
    give("minecraft:water_bucket")
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(2)
    setBlock(BlockPos(0, -60, 0), "minecraft:cobweb")
    awaitServer("block 0 -60 0 minecraft:cobweb")
    val waterEscaped = agent.run(context, 400, "Failed live water-bucket cobweb escape") {
        TrapEscape.escape(agent = this, senses = senses, maxTicks = 120)
    }
    check(waterEscaped) { "TrapEscape.escape returned false for water-bucket cobweb" }
    val webCleared = context.fromClient { mc ->
        val block = checkNotNull(mc.level).getBlockState(BlockPos(0, -60, 0)).block
        block != McBlocks.COBWEB
    }
    check(webCleared) { "Cobweb at (0, -60, 0) was not cleared by water bucket" }

    // Part 2: Cobweb foot-trap cleared with shears when no water bucket is carried
    run("clear $playerName")
    fill(BlockPos(-4, -60, -4), BlockPos(4, -58, 4), "minecraft:air")
    give("minecraft:shears")
    moveTo(Vec3(2.5, -60.0, 0.5))
    ticks(2)
    setBlock(BlockPos(2, -60, 0), "minecraft:cobweb")
    awaitServer("block 2 -60 0 minecraft:cobweb")
    val shearsEscaped = agent.run(context, 400, "Failed live shears cobweb escape") {
        TrapEscape.escape(agent = this, senses = senses, maxTicks = 120)
    }
    check(shearsEscaped) { "TrapEscape.escape returned false for shears cobweb" }
    awaitServer("block 2 -60 0 minecraft:air")
}

private fun GameTestScope.verifyLiveScalableFarmExpansion(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -56, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:dirt")
    fill(BlockPos(-4, -61, -2), BlockPos(0, -61, -2), "minecraft:water")
    fill(BlockPos(-4, -61, -1), BlockPos(0, -61, -1), "minecraft:sand")
    setBlock(BlockPos(-4, -60, -1), "minecraft:sugar_cane")
    setBlock(BlockPos(3, -60, -1), "minecraft:bamboo")
    awaitServer("block -4 -60 -1 minecraft:sugar_cane")
    awaitServer("block 3 -60 -1 minecraft:bamboo")

    give("minecraft:sugar_cane", 4)
    give("minecraft:bamboo", 4)
    moveTo(Vec3(0.5, -60.0, 1.5))
    ticks(4)

    val planted = agent.run(context, 900, "Failed live cash-crop plot expansion") {
        SmpFarm.expandCrops(
            agent = this,
            center = AgentBlockPos(0, -60, -1),
            options = FarmOptions(range = 8.0, expandFarm = true, expandReserve = 0),
        )
    }
    check(planted >= 4) { "Expected >= 4 newly expanded crop stalks on live chunks, got $planted" }
    val caneGrown = context.fromClient { mc ->
        val level = checkNotNull(mc.level)
        (-4..0).count { x -> level.getBlockState(BlockPos(x, -60, -1)).block == McBlocks.SUGAR_CANE }
    }
    val bambooGrown = context.fromClient { mc ->
        val level = checkNotNull(mc.level)
        (1..5).sumOf { x ->
            (-3..1).count { z ->
                val block = level.getBlockState(BlockPos(x, -60, z)).block
                block == McBlocks.BAMBOO || block == McBlocks.BAMBOO_SAPLING
            }
        }
    }
    check(caneGrown >= 2) { "Expected sugar-cane row expanded to >= 2 stalks, got $caneGrown" }
    check(bambooGrown >= 2) { "Expected bamboo plot expanded to >= 2 stalks, got $bambooGrown" }
}

private fun liveNeutralSenses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(0.5, -60.0, 20.5)
    override fun sendCommand(command: String) = Unit
}
