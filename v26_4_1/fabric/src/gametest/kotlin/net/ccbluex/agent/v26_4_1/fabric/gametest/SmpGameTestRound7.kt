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
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.PortalSafety
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.Senses
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.io.File
import java.nio.file.Files
import java.util.function.Consumer
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3

/**
 * Round 7 live 26.4.1 client game-test verifications: automatic [SmpSnapshotStore] checkpointing + `.bak` corruption
 * self-healing, live Nether ore and End chorus harvesting on real 26.4.1 chunks, and pre-portal quick-stash + void-edge
 * detection.
 *
 * @agent gemini-4-neon
 */
internal fun GameTestScope.verifyLiveRound7CheckpointsHarvestAndVoidSafety(agent: TestAgent) {
    verifyLiveSnapshotStoreBakRecovery(agent)
    verifyLiveDimensionOreAndChorusHarvest(agent)
    verifyLivePrePortalStashAndVoidDetection(agent)
}

private fun GameTestScope.verifyLiveSnapshotStoreBakRecovery(agent: TestAgent) {
    val tempDir = Files.createTempDirectory("smp-r7-store").toFile()
    try {
        val file = File(tempDir, "live-store.json")
        val store = SmpSnapshotStore(file)
        val owStash = StashState(
            home = AgentBlockPos(500, 12, 500),
            chest = AgentBlockPos(502, 12, 500),
            isSealed = true,
            stashedItems = 12,
            dimensionId = Level.OVERWORLD,
        )
        context.onClient {
            val profile = LevelSenses.Profile(
                ownName = playerName,
                party = PartyOptions(role = Role.TRADER, trustedTeammates = setOf("LiveStoreAlly")),
            )
            val senses = LevelSenses(agent.agent.body.level, profile, Consumer {})
            val smp1 = senses.createGameMode(restock = RestockOptions(enabled = false), initialStash = owStash)
                .withSnapshotStore(store, SnapshotCheckpointOptions(intervalTicks = 1))
            smp1.tick(agent.agent)
            smp1.tick(agent.agent)
            smp1.stop(agent.agent)
            check(store.saveCount >= 2) { "Expected >=2 store saves for .bak rotation, got ${store.saveCount}" }
            check(store.backupFile.isFile) { "Missing .bak rotation file" }

            file.writeText("""{"schemaVersion": 2, "corrupt""")
            val smp2 = senses.createGameMode(restock = RestockOptions(enabled = false))
            check(store.restoreInto(smp2)) { "Expected .bak recovery into fresh live Smp" }
            check(store.backupRecoveries == 1) { "Expected 1 backup recovery, got ${store.backupRecoveries}" }
            check(SmpSnapshotCodec.load(file) != null) { "Expected primary file self-healed after .bak recovery" }
            smp2.tick(agent.agent)
            check(smp2.stashIn(Level.OVERWORLD) == owStash) { "Lost Overworld vault after .bak recovery" }
            smp2.stop(agent.agent)
        }
    } finally {
        tempDir.deleteRecursively()
    }
}

private fun GameTestScope.verifyLiveDimensionOreAndChorusHarvest(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:netherrack")
    setBlock(BlockPos(2, -60, 0), "minecraft:nether_quartz_ore")
    setBlock(BlockPos(2, -60, 1), "minecraft:nether_gold_ore")
    awaitServer("block 2 -60 0 minecraft:nether_quartz_ore")
    awaitServer("block 2 -60 1 minecraft:nether_gold_ore")
    give("minecraft:iron_pickaxe")
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound7Senses()
    val mined = agent.run(context, 600, "Failed live Nether ore harvesting") {
        val quartzPos = AgentBlockPos(2, -60, 0)
        val goldPos = AgentBlockPos(2, -60, 1)
        val dugQ = dig(quartzPos, forDrops = true)
        val dugG = dig(goldPos, forDrops = true)
        check(dugQ && dugG) { "Expected live quartz ($dugQ) and gold ($dugG) ore mined" }
        dugQ && dugG
    }
    check(mined)
    awaitServer("block 2 -60 0 minecraft:air")
    awaitServer("block 2 -60 1 minecraft:air")

    // Also verify real End chorus flower + plant placement & mining on live 26.4.1 chunks
    setBlock(BlockPos(-2, -61, 0), "minecraft:end_stone")
    setBlock(BlockPos(-2, -60, 0), "minecraft:chorus_plant[down=true,up=true]")
    setBlock(BlockPos(-2, -59, 0), "minecraft:chorus_flower")
    awaitServer("block -2 -59 0 minecraft:chorus_flower")
    agent.run(context, 500, "Failed live chorus flower harvest") {
        val dugFlower = dig(AgentBlockPos(-2, -59, 0), forDrops = false)
        check(dugFlower) { "Expected live chorus_flower harvested" }
    }
    awaitServer("block -2 -59 0 minecraft:air")
    check(senses.commands.utility.enderChest == "/ec")
}

private fun GameTestScope.verifyLivePrePortalStashAndVoidDetection(agent: TestAgent) {
    run("clear $playerName")
    fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
    fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:stone")
    fill(BlockPos(4, -64, 4), BlockPos(4, -60, 4), "minecraft:air")
    fill(BlockPos(-1, -61, 3), BlockPos(2, -57, 3), "minecraft:obsidian")
    fill(BlockPos(0, -60, 3), BlockPos(1, -58, 3), "minecraft:nether_portal[axis=x]")
    awaitServer("block 0 -60 3 minecraft:nether_portal")
    awaitServer("block 4 -64 4 minecraft:air")
    give("minecraft:diamond", 8)
    moveTo(Vec3(0.5, -60.0, 0.5))
    ticks(4)

    val senses = liveRound7Senses()
    try {
        val needsStash = context.fromClient {
            PortalSafety.needsPrePortalStash(agent.agent, senses, portalRadius = 6)
        }
        val solidOverVoid = context.fromClient {
            PortalSafety.isOverVoid(agent.agent.body.level, AgentBlockPos(0, -60, 0))
        }
        val holeOverVoid = context.fromClient {
            PortalSafety.isOverVoid(agent.agent.body.level, AgentBlockPos(4, -60, 4))
        }
        val nearVoidEdge = context.fromClient {
            PortalSafety.isNearVoidEdge(agent.agent.body.level, AgentBlockPos(3, -60, 4), radius = 1)
        }
        check(needsStash) { "Expected needsPrePortalStash=true near live nether_portal carrying diamonds" }
        check(!solidOverVoid) { "Expected solid stone ground not flagged as over void" }
        check(holeOverVoid) { "Expected real 26.4.1 open void column flagged as over void" }
        check(nearVoidEdge) { "Expected adjacent ledge cell flagged as near void edge" }
        check(carried(Items.DIAMOND) == 8) { "Expected 8 diamonds carried" }
    } finally {
        fill(BlockPos(-6, -60, -6), BlockPos(6, -55, 6), "minecraft:air")
        setBlock(BlockPos(4, -64, 4), "minecraft:bedrock")
        fill(BlockPos(4, -63, 4), BlockPos(4, -62, 4), "minecraft:dirt")
        fill(BlockPos(-6, -61, -6), BlockPos(6, -61, 6), "minecraft:grass_block")
    }
}

private fun liveRound7Senses(): Senses = object : Senses {
    override val state: RoundState = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int = 0
    override fun isOpponent(entity: Entity): Boolean = false
    override fun isTeammate(entity: Entity): Boolean = false
    override val isSpectator: Boolean = false
    override val ownSpawn: AgentVec3 = AgentVec3(50.0, -60.0, 50.0)
    override val commands: Commands = Commands(utility = UtilityCommands(enderChest = "/ec"))
    override fun sendCommand(command: String) = Unit
}
