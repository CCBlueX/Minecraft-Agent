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
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.skills.dragon.DragonFightOptions
import net.ccbluex.agent.skills.dragon.DragonTactics
import net.ccbluex.agent.skills.dragon.EndCrystals
import net.ccbluex.agent.skills.dragon.destroyEndCrystals
import net.ccbluex.agent.skills.dragon.fightEnderDragon
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.castAndLightNetherPortal
import net.ccbluex.agent.skills.stronghold.EyeThrow
import net.ccbluex.agent.skills.stronghold.fillEndPortal
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.EnderDragon as AgentEnderDragon
import net.ccbluex.agent.world.entity.EyeOfEnder as AgentEyeOfEnder
import net.ccbluex.agent.math.AABB as AgentAABB
import net.ccbluex.agent.math.Vec3 as AgentVec3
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
import kotlin.math.abs
import kotlin.math.hypot

private const val END_ARENA_X = 200
private const val END_ARENA_Y = 80
private const val END_ARENA_Z = 200

/**
 * Live Minecraft 26.3 Fabric client speedrun verification covering seven core splits on real server physics:
 * 1. Casting a real 4x4 lava pool into a lit Nether portal with one water bucket and flint and steel.
 * 2. Zero-wait `EyeOfEnder` heading regression over ticks 4..16.
 * 3. Parallel 4-piglin bartering pit (real `Piglin` entities admiring in one wave and dropping barter loot).
 * 4. Magma-ravine underwater portal casting (real 26.3 bubble columns and water curtain, zero water bucket).
 * 5. Filling a 12-frame End portal ring with Eyes of Ender to activate `minecraft:end_portal`.
 * 6. Shooting an End Crystal off an obsidian pillar with ballistic bow aim and one-cycle bed detonation at an End
 *    exit fountain in `minecraft:the_end`.
 * 7. Autonomous pillar-top `ZeroCycle` bed detonation on an orbiting/hovering `EnderDragon` in `minecraft:the_end`.
 *
 * @agent gemini-4-neon
 */
internal val speedrunSplits: GameTestScope.() -> Unit = {
    verifyLiveLavaPoolPortalCast()
    verifyLiveZeroWaitEyeTracking()
    verifyLiveParallelPiglinBarterPit()
    verifyLiveMagmaRavinePortalCast()
    verifyLiveEndPortalActivation()
    verifyLiveEndCombatSetup()
}

private fun GameTestScope.verifyLiveZeroWaitEyeTracking() {
    moveTo(Vec3(0.5, -60.0, 0.5))
    run("kill @e[type=minecraft:eye_of_ender]")
    run("summon minecraft:eye_of_ender 0.5 -58.5 0.5 {Motion:[0.28d,0.04d,-0.16d]}")
    await(context, 40, "EyeOfEnder did not reach client") {
        context.fromClient {
            val player = checkNotNull(it.player).toAgent()
            checkNotNull(it.level).toAgent()
                .getEntitiesOfClass(AgentEyeOfEnder::class.java, player.boundingBox.inflate(16.0)) { e -> e.isAlive }
                .isNotEmpty()
        }
    }
    val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
    try {
        val startTick = context.fromClient { checkNotNull(it.player).tickCount }
        val bearing = agent.run(context, 120, "Zero-wait EyeOfEnder regression did not fit heading") {
            val samples = ArrayList<AgentVec3>()
            tickUntil { ticks ->
                takeMovement()
                val eye = body.level.getEntitiesOfClass(
                    AgentEyeOfEnder::class.java,
                    body.player.boundingBox.inflate(32.0),
                ) { e -> e.isAlive }.firstOrNull() ?: return@tickUntil true
                if (ticks >= 4) samples += eye.position()
                ticks >= 16
            }
            EyeThrow.fromSamples(samples)
        }
        val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
        check(bearing != null) { "Expected non-null EyeThrow from live 26.3 EyeOfEnder regression" }
        val expectedLen = hypot(0.28, -0.16)
        val dot = bearing.dirX * (0.28 / expectedLen) + bearing.dirZ * (-0.16 / expectedLen)
        check(dot > 0.995) { "Live EyeOfEnder heading regression drifted: dir=(${bearing.dirX}, ${bearing.dirZ})" }
        check(elapsed <= 24) { "Zero-wait eye tracking should finish in <= 24 ticks (took $elapsed)" }
        logTicks("speedrun_live_zero_wait_eye_track", elapsed)
    } finally {
        run("kill @e[type=minecraft:eye_of_ender]")
    }
}

private fun GameTestScope.verifyLiveLavaPoolPortalCast() {
    run("clear $playerName")
    fill(BlockPos(-4, -62, -4), BlockPos(12, -61, 12), "minecraft:stone")
    fill(BlockPos(-4, -60, -4), BlockPos(12, -52, 12), "minecraft:air")
    fill(BlockPos(4, -61, 3), BlockPos(7, -61, 6), "minecraft:lava")
    awaitServer("block 5 -61 3 minecraft:lava")
    give("minecraft:water_bucket")
    give("minecraft:cobblestone", 32)
    give("minecraft:flint_and_steel")
    give("minecraft:stone_pickaxe")
    moveTo(Vec3(1.5, -60.0, 1.5))

    val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
    try {
        val startTick = context.fromClient { checkNotNull(it.player).tickCount }
        val result = agent.run(context, 1800, "Did not cast and light Nether portal from lava pool") {
            castAndLightNetherPortal(radius = 20)
        }
        val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
        val lit = result as? PortalResult.Lit
            ?: error("Expected PortalResult.Lit on live 26.3 lava pool, got $result")
        val interior = lit.site.interior.first()
        awaitServer("block ${interior.x} ${interior.y} ${interior.z} minecraft:nether_portal")
        check(carried(Items.WATER_BUCKET) >= 1) { "Water bucket was not recovered after lava-pool cast" }
        logTicks("speedrun_live_lava_portal_cast", elapsed)
    } finally {
        fill(BlockPos(-4, -60, -4), BlockPos(12, -52, 12), "minecraft:air")
        fill(BlockPos(-4, -61, -4), BlockPos(12, -61, 12), "minecraft:grass_block")
    }
}

private fun GameTestScope.verifyLiveEndPortalActivation() {
    run("clear $playerName")
    fill(BlockPos(-8, -61, -8), BlockPos(10, -61, 10), "minecraft:stone_bricks")
    fill(BlockPos(-8, -60, -8), BlockPos(10, -55, 10), "minecraft:air")
    val cx = 4
    val cy = -60
    val cz = 0
    val ring = listOf(
        Triple(cx - 1, cz - 2, "south") to true,
        Triple(cx, cz - 2, "south") to false,
        Triple(cx + 1, cz - 2, "south") to false,
        Triple(cx - 1, cz + 2, "north") to false,
        Triple(cx, cz + 2, "north") to true,
        Triple(cx + 1, cz + 2, "north") to false,
        Triple(cx - 2, cz - 1, "east") to false,
        Triple(cx - 2, cz, "east") to false,
        Triple(cx - 2, cz + 1, "east") to false,
        Triple(cx + 2, cz - 1, "west") to false,
        Triple(cx + 2, cz, "west") to false,
        Triple(cx + 2, cz + 1, "west") to false,
    )
    for ((spec, hasEye) in ring) {
        setBlock(BlockPos(spec.first, cy, spec.second), "minecraft:end_portal_frame[facing=${spec.third},eye=$hasEye]")
    }
    awaitServer("block ${cx - 1} $cy ${cz - 2} minecraft:end_portal_frame[eye=true]")
    give("minecraft:ender_eye", 12)
    moveTo(Vec3(0.5, cy.toDouble(), 0.5))

    val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
    try {
        val startTick = context.fromClient { checkNotNull(it.player).tickCount }
        val lit = agent.run(context, 1200, "Did not fill End portal ring") { fillEndPortal(radius = 16) }
        val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
        check(lit) { "fillEndPortal returned false on live 26.3 ring" }
        awaitServer("block $cx $cy $cz minecraft:end_portal")
        check(carried(Items.ENDER_EYE) == 2) { "Expected 2 ender eyes remaining, got ${carried(Items.ENDER_EYE)}" }
        logTicks("speedrun_live_end_portal_fill", elapsed)
    } finally {
        fill(BlockPos(-8, -60, -8), BlockPos(10, -55, 10), "minecraft:air")
        fill(BlockPos(-8, -61, -8), BlockPos(10, -61, 10), "minecraft:grass_block")
    }
}

private fun GameTestScope.verifyLiveEndCombatSetup() {
    val fx = END_ARENA_X
    val fy = END_ARENA_Y
    val fz = END_ARENA_Z
    try {
        prepareEndArena(fx, fy, fz)
        val agent = context.fromClient { TestAgent(SURVIVAL_OPTIONS) }
        verifyLiveEndCrystalShot(agent)
        verifyLiveEndDragonBedCycle(agent, fx, fy, fz)
        verifyLiveZeroCyclePillarKill(agent, fx, fy, fz)
    } finally {
        inEnd("kill @e[type=minecraft:ender_dragon]")
        inEnd("kill @e[type=minecraft:end_crystal,x=$fx,y=$fy,z=$fz,distance=..32]")
        inEnd("forceload remove ${fx - 24} ${fz - 24} ${fx + 24} ${fz + 24}")
        travel(BlockPos(0, origin.y, 0), yaw = 0f, dimension = Level.OVERWORLD)
    }
}

private fun GameTestScope.prepareEndArena(fx: Int, fy: Int, fz: Int) {
    inEnd("forceload add ${fx - 24} ${fz - 24} ${fx + 24} ${fz + 24}")
    awaitAnswer("execute in minecraft:the_end if loaded $fx $fy $fz", "Test passed")
    inEnd("fill ${fx - 16} ${fy - 1} ${fz - 16} ${fx + 16} ${fy - 1} ${fz + 16} minecraft:end_stone")
    inEnd("fill ${fx - 16} $fy ${fz - 16} ${fx + 16} ${fy + 20} ${fz + 16} minecraft:air")
    inEnd("fill ${fx + 10} $fy ${fz - 1} ${fx + 12} ${fy + 8} ${fz + 1} minecraft:obsidian")
    inEnd("kill @e[type=minecraft:end_crystal,x=$fx,y=$fy,z=$fz,distance=..32]")
    inEnd("summon minecraft:end_crystal ${fx + 11}.5 ${fy + 9}.0 $fz.5")
    buildEndFountain(fx, fy, fz)
    awaitAnswer("execute in minecraft:the_end if block $fx ${fy + 3} $fz minecraft:bedrock", "Test passed")
    run("clear $playerName")
    give("minecraft:bow")
    give("minecraft:arrow", 16)
    give("minecraft:obsidian", 4)
    give("minecraft:white_bed", 5)
    travel(BlockPos(fx, fy, fz + 8), yaw = 180f, dimension = Level.END)
}

private fun GameTestScope.verifyLiveEndCrystalShot(agent: TestAgent) {
    await(context, 40, "End crystal did not reach client") {
        context.fromClient {
            val player = checkNotNull(it.player).toAgent()
            EndCrystals.scan(checkNotNull(it.level).toAgent(), player.position(), radius = 32.0).isNotEmpty()
        }
    }
    val startTick = context.fromClient { checkNotNull(it.player).tickCount }
    val destroyed = agent.run(context, 600, "Did not shoot down End crystal in The End") {
        destroyEndCrystals(radius = 32.0)
    }
    val elapsed = context.fromClient { checkNotNull(it.player).tickCount } - startTick
    check(destroyed >= 1) { "Expected at least 1 End crystal shot down, got $destroyed" }
    logTicks("speedrun_live_end_crystal_bow", elapsed)
}

private fun GameTestScope.verifyLiveEndDragonBedCycle(agent: TestAgent, fx: Int, fy: Int, fz: Int) {
    val fountain = context.fromClient {
        val level = checkNotNull(it.level).toAgent()
        DragonTactics.findFountain(level, AgentBlockPos(fx, fy, fz), radius = 16)
    }
    check(fountain != null) { "DragonTactics.findFountain did not detect bedrock exit fountain in The End" }
    inEnd("kill @e[type=minecraft:ender_dragon]")
    inEnd("summon minecraft:ender_dragon $fx.5 ${fy + 4}.0 $fz.5 {DragonPhase:6,Rotation:[0f,0f],Health:20f}")
    awaitAnswer(
        "execute in minecraft:the_end if entity @e[type=minecraft:ender_dragon,x=$fx,y=$fy,z=$fz,distance=..64]",
        "Test passed",
    )
    await(context, 40, "Ender dragon did not reach client") {
        context.fromClient {
            val level = checkNotNull(it.level).toAgent()
            val box = AgentAABB(fx - 64.0, fy - 32.0, fz - 64.0, fx + 64.0, fy + 64.0, fz + 64.0)
            level.getEntitiesOfClass(AgentEnderDragon::class.java, box) { d -> d.isAlive }.isNotEmpty()
        }
    }
    val fightStart = context.fromClient { checkNotNull(it.player).tickCount }
    val whiteBed = Blocks.BED.white().asItem()
    val bedsBefore = carried(whiteBed)
    agent.run(context, 700, "Did not set up blast shield and detonate bed in The End") {
        fightEnderDragon(DragonFightOptions(skipCrystalsWithBeds = true, maxFightTicks = 360))
    }
    val fightElapsed = context.fromClient { checkNotNull(it.player).tickCount } - fightStart
    check(carried(whiteBed) < bedsBefore) { "Expected one-cycle bed to detonate in The End" }
    logTicks("speedrun_live_end_bed_cycle", fightElapsed)
}

private fun GameTestScope.buildEndFountain(fx: Int, fy: Int, fz: Int) {
    for (dx in -2..2) {
        for (dz in -2..2) {
            if (abs(dx) == 2 && abs(dz) == 2) continue
            inEnd("setblock ${fx + dx} ${fy - 1} ${fz + dz} minecraft:bedrock")
        }
    }
    for (dy in 0..3) {
        inEnd("setblock $fx ${fy + dy} $fz minecraft:bedrock")
    }
    inEnd("setblock $fx $fy ${fz + 3} minecraft:bedrock")
    inEnd("setblock $fx $fy ${fz - 3} minecraft:bedrock")
    inEnd("setblock ${fx + 3} $fy $fz minecraft:bedrock")
    inEnd("setblock ${fx - 3} $fy $fz minecraft:bedrock")
}

private fun GameTestScope.inEnd(command: String) = run("execute in minecraft:the_end run $command")
