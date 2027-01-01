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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.LevelRoundSenses
import net.ccbluex.agent.skills.games.RoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.Predicate

/**
 * [Senses] of a bot on the server that runs it, which the [config] describes and [commandSink] takes commands for.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class LevelSenses @JvmOverloads constructor(
    level: Level,
    ownName: String,
    private val config: SmpConfig,
    private val commandSink: Consumer<String>,
    private val mayModify: Predicate<BlockPos>? = null,
    private val clock: LongSupplier = LongSupplier(System::currentTimeMillis),
) : LevelRoundSenses(level, Facts(ownName)), Senses {
    override val commands: Commands get() = config.commands
    override val spawnRadius: Double get() = config.spawnRadius
    override val heartItem: ItemMatch? get() = config.options.lifesteal.heartItem
    override val clockMillis: Long get() = clock.asLong
    override val economy: Economy? get() = config.economy ?: NoEconomy.takeIf { commands.market != MarketCommands() }

    override val ownSpawn: Vec3
        get() = config.spawn ?: super.ownSpawn ?: Vec3.atBottomCenterOf(level.respawnPos)

    override val isInSpawn: Boolean
        get() = self?.let { spawnRadius > 0.0 && it.position().distanceTo(ownSpawn) <= spawnRadius } ?: false

    override var serverHome: BlockPos? = null
        private set

    override var activeGrave: Grave? = null
        internal set

    override fun sendCommand(command: String): Unit = commandSink.accept(command)

    override fun onHomeSet(pos: BlockPos) {
        serverHome = pos.immutable()
    }

    @JvmOverloads
    public fun onDeath(pos: BlockPos, causedByLava: Boolean = false) {
        activeGrave = Grave(pos.immutable(), clockMillis, causedByLava)
    }

    override fun onGraveCleared(grave: Grave) {
        if (activeGrave == grave) activeGrave = null
    }

    override fun isTeammate(entity: Entity): Boolean =
        entity is Player && entity !== self && config.party.isTrusted(entity.scoreboardName)

    override fun canModify(pos: BlockPos): Boolean =
        (spawnRadius <= 0.0 || !pos.closerToCenterThan(ownSpawn, spawnRadius)) && mayModify?.test(pos) != false

    override fun scan(): Unit = Unit

    private object NoEconomy : Economy {
        override val balance: Double get() = 0.0

        override fun sellMultiplier(category: String): Double = 1.0
    }

    private class Facts(override val ownName: String) : RoundFacts {
        override val state: RoundState get() = RoundState.PLAYING
        override val countdownSeconds: Int? get() = null
        override val matchSeconds: Int get() = 0
    }
}
