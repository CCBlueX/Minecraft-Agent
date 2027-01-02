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
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.BasesSnapshot
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.Session
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.StashOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.StatusKind
import net.ccbluex.agent.skills.games.smp.StatusRules
import net.ccbluex.agent.skills.games.smp.TeleportCommands
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.OwnAuction
import net.ccbluex.agent.skills.market.OwnOrder
import net.ccbluex.agent.world.Level
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.give
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.Vec3
import java.io.File
import java.nio.file.Files
import java.util.function.Consumer
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.world.item.Items as AgentItems

private val OVERWORLD_BASE = StashState(
    home = AgentBlockPos(500, 12, 500),
    chest = AgentBlockPos(502, 12, 500),
    isSealed = true,
    stashedItems = 16,
    sealPos = AgentBlockPos(500, 14, 500),
    dimensionId = Level.OVERWORLD,
)
private val NETHER_BASE = StashState(
    home = AgentBlockPos(32, 64, 32),
    chest = AgentBlockPos(33, 64, 32),
    isSealed = true,
    stashedItems = 8,
    sealPos = AgentBlockPos(32, 66, 32),
    dimensionId = Level.NETHER,
)

/**
 * The bases a bot builds, and what it remembers of them and of the server.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpBase: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::remembersWhatTheServerToldIt,
    GameTestScope::readsBothBasesBackFromDisk,
    GameTestScope::loadsTheBackupOfABrokenFile,
    GameTestScope::buildsAHiddenVault,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.remembersWhatTheServerToldIt(agent: TestAgent) {
    clearArena()
    val rules = StatusRules()
        .with(StatusKind.BALANCE, """balance:\s*(?<value>.+)""")
        .with(StatusKind.MULTIPLIER, """(?<category>\w+) multiplier:\s*(?<value>.+)""")
        .with(StatusKind.HEARTS, """hearts:\s*(?<value>.+)""")
        .with(StatusKind.COMBAT_TAG, """combat timer:\s*(?<value>.+)""")
        .with(StatusKind.TELEPORT_HERE_REQUEST, """(?<value>\w+) has requested that you teleport to them""")
    val stash = StashState(home = AgentBlockPos(0, -60, 0), chest = AgentBlockPos(2, -60, 0))
    val config = smpConfig()
        .withCommands(Commands(utility = UtilityCommands(denyTeleport = "/tpdeny")))
        .withParty(PartyOptions(trustedTeammates = setOf("LiveAlly")))
        .withRules(rules)
    val sent = ArrayList<String>()
    context.onClient {
        val first = newSmp(agent, config.withStash(stash), sent::add)
        first.onScoreboard(listOf("§6SMP", "§eBalance: §a$9.5K", "§bCrops Multiplier: §a2.0x", "§cHearts: §f12"))
        first.onActionBar("§cCombat Timer: 8s")
        first.onServerMessage("§cStrangerTrap has requested that you teleport to them.")
        val session = first.begin(agent)
        check(session.senses.combatTagTicks > 0) { "Forgot the combat timer" }
        check(session.senses.hearts == 12) { "Reads ${session.senses.hearts} hearts, not 12" }
        val saved = checkNotNull(first.snapshot())
        first.stop(agent.agent)
        check(saved.bases.stashes[Level.OVERWORLD]?.home == stash.home) { "The snapshot has no home: $saved" }
        check(saved.market.balance == 9_500.0) { "The snapshot has another balance: $saved" }

        val second = newSmp(agent, config)
        second.restore(saved)
        val restored = second.begin(agent).stash
        check(restored.home == stash.home && restored.chest == stash.chest) { "Lost its base: $restored" }
        check(second.snapshot()?.market == saved.market) { "Lost what it knew of the market" }
        second.stop(agent.agent)
    }
    check("/tpdeny" in sent) { "Did not deny the request of a stranger: $sent" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.readsBothBasesBackFromDisk(agent: TestAgent) = inTemporaryFolder { folder ->
    val file = SnapshotFile(SmpSnapshot::class.java, File(folder, "bases.json"))
    val saved = SmpSnapshot(
        bases = BasesSnapshot(mapOf(Level.OVERWORLD to OVERWORLD_BASE, Level.NETHER to NETHER_BASE)),
        auctions = AuctionBook.Snapshot(
            auctions = listOf(OwnAuction(1, AgentItems.DIAMOND, 4, 1_500.0, 20L)),
            orders = listOf(OwnOrder(AgentItems.KELP, 64, 5.0, AgentItems.DRIED_KELP_BLOCK, 900.0)),
            nextId = 2,
        ),
    )
    file.save(saved)
    file.flush()
    check(file.file.isFile) { "Wrote no file" }
    check(folder.listFiles().orEmpty().none { it.name.endsWith(".tmp") }) { "Left a .tmp file behind" }
    check(file.load().join() == saved) { "Read something else than it saved" }

    val smp = context.fromClient { newSmp(agent, smpConfig(), file = file) }
    val session = playUntilLoaded(agent, smp)
    val stash = context.fromClient { session.stash }
    check(stash == OVERWORLD_BASE) { "Lost the base in the overworld: $stash" }
    val nether = context.fromClient { smp.snapshot() }?.bases?.stashes?.get(Level.NETHER)
    check(nether == NETHER_BASE) { "Lost the base in the nether: $nether" }
    check(session.auctions.auctions.size == 1) { "Lost its auction" }
    check(session.auctions.orders.size == 1) { "Lost its order" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.loadsTheBackupOfABrokenFile(agent: TestAgent) = inTemporaryFolder { folder ->
    val file = SnapshotFile(SmpSnapshot::class.java, File(folder, "backup.json"))
    val first = context.fromClient { newSmp(agent, smpConfig().withStash(OVERWORLD_BASE), file = file) }
    playUntilLoaded(agent, first)
    repeat(2) {
        context.onClient {
            first.begin(agent)
            first.save()
            first.stop(agent.agent)
        }
        file.flush()
    }
    check(file.backup.isFile) { "Kept no backup" }
    file.file.writeText("""{"bases": {"stashes""")

    val second = context.fromClient { newSmp(agent, smpConfig(), file = file) }
    val session = playUntilLoaded(agent, second)
    val stash = context.fromClient { session.stash }
    check(stash == OVERWORLD_BASE) { "Did not load the backup: $stash" }
    context.onClient {
        second.begin(agent)
        second.save()
        second.stop(agent.agent)
    }
    file.flush()
    file.backup.delete()
    val repaired = file.load().join()
    check(repaired?.bases?.stashes?.get(Level.OVERWORLD) == OVERWORLD_BASE) { "Did not repair the file: $repaired" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.buildsAHiddenVault(agent: TestAgent) {
    clearArena("minecraft:grass_block")
    give("minecraft:iron_shovel")
    give("minecraft:cobblestone", 16)
    give("minecraft:chest")
    moveTo(Vec3(0.5, -60.0, 2.5))
    ticks(4)
    val config = smpConfig("BuildingBase", options = Options(stash = StashOptions(minBaseOffset = 12.0)))
        .withCommands(
            Commands(teleport = TeleportCommands(setHome = "/sethome vault", confirmSetHomeTwice = true)),
        )
    val sent = ArrayList<String>()
    val session = playSmp(
        agent,
        config,
        1200,
        "Did not build a vault",
        commandSink = sent::add,
        prepare = startingFrom(SmpSnapshot(bases = BasesSnapshot(landing = AgentBlockPos(0, -60, 16)))),
    ) { it.done("BuildingBase") > 0 }

    val stash = context.fromClient { session.stash }
    val home = checkNotNull(stash.home) { "The vault has no home" }
    val chest = checkNotNull(stash.chest) { "The vault has no chest" }
    check(stash.isSealed) { "The vault is open" }
    check(home.y <= -63) { "The vault is at y=${home.y}, not below -62" }
    check(session.senses.serverHome == home) { "Set its home at ${session.senses.serverHome}, not $home" }
    check(sent.count { it == "/sethome vault" } == 2) { "Did not confirm its home: $sent" }
    awaitServer("block ${chest.x} ${chest.y} ${chest.z} minecraft:chest")
    val isRoofed = context.fromClient { client ->
        val level = checkNotNull(client.level)
        val roof = BlockPos(home.x, home.y + 2, home.z)
        level.getBlockState(roof).isFaceSturdy(level, roof, Direction.DOWN)
    }
    check(isRoofed) { "No solid roof over $home" }
}

/**
 * @agent claude-opus-5-6
 */
private fun inTemporaryFolder(test: (File) -> Unit) {
    val folder = Files.createTempDirectory("smp-base").toFile()
    try {
        test(folder)
    } finally {
        folder.deleteRecursively()
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.newSmp(
    agent: TestAgent,
    config: SmpConfig,
    sink: (String) -> Unit = {},
    file: SnapshotFile<SmpSnapshot>? = null,
): Smp = Smp(LevelSenses(agent.agent.body.level, playerName, config, Consumer(sink)), config, file)

/**
 * @agent claude-opus-5-6
 */
private fun Smp.begin(agent: TestAgent): Session {
    tick(agent.agent)
    return checkNotNull(session) { "Did not begin to play" }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.playUntilLoaded(agent: TestAgent, smp: Smp): Session {
    var played: Session? = null
    agent.play(context, smp, 200, "Did not read its file") {
        played = smp.session
        played != null
    }
    return checkNotNull(played)
}
