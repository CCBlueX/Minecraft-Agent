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
 * [Senses] read from a [level], for hosts that only bring a [Profile] and a way to send commands.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class LevelSenses @JvmOverloads constructor(
    level: Level,
    public val profile: Profile,
    private val commandSink: Consumer<String>,
    private val baseEconomy: Economy? = null,
    override val heartItem: ItemMatch? = null,
    private val mayModify: Predicate<BlockPos>? = null,
    private val clock: LongSupplier = LongSupplier(System::currentTimeMillis),
) : LevelRoundSenses(level, Facts(profile.ownName)), Senses {

    /**
     * What the host knows about the bot and its server.
     *
     * @agent gemini-4-neon
     */
    public data class Profile @JvmOverloads constructor(
        public val ownName: String,
        public val commands: Commands = Commands.NONE,
        public val statusRules: StatusRules = sampleRules,
        public val options: Options = Options(),
        public val party: PartyOptions = PartyOptions(),
        public val spawnRadius: Double = 128.0,
        public val spawnCenter: Vec3? = null,
    )

    override val commands: Commands get() = profile.commands
    override val spawnRadius: Double get() = profile.spawnRadius

    override val ownSpawn: Vec3
        get() = profile.spawnCenter ?: super.ownSpawn ?: Vec3.atBottomCenterOf(level.respawnPos)

    override val isInSpawn: Boolean
        get() = self?.let { spawnRadius > 0.0 && it.position().distanceTo(ownSpawn) <= spawnRadius } ?: false

    override var serverHome: BlockPos? = null
        private set

    override var activeGrave: Grave? = null
        private set

    override val clockMillis: Long get() = clock.asLong

    override val economy: Economy?
        get() = baseEconomy ?: NoEconomy.takeIf { commands.market != MarketCommands() }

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
        entity is Player && entity !== self && profile.party.isTrusted(entity.scoreboardName)

    override fun canModify(pos: BlockPos): Boolean {
        if (spawnRadius > 0.0 && pos.closerToCenterThan(ownSpawn, spawnRadius)) return false
        return mayModify?.test(pos) != false
    }

    @JvmOverloads
    public fun createGameMode(
        restock: RestockOptions = RestockOptions(),
        kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
        initialStash: StashState = StashState(),
    ): Smp = Smp(
        smpSenses = this,
        options = profile.options,
        initialStash = initialStash,
        statusRules = profile.statusRules,
        restock = restock,
        party = profile.party,
        kitRenewal = kitRenewal,
    )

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
