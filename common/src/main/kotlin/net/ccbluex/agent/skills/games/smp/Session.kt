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

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.danger.Dangers
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.bedwars.fight
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.EnumMap
import java.util.function.BooleanSupplier

/**
 * One bot playing on a survival server, as its tasks see it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Session internal constructor(
    public val agent: Agent,
    hostSenses: Senses,
    public val config: SmpConfig,
    private val save: (SmpSnapshot) -> Unit = {},
) {
    public val options: Options get() = config.options

    public var ticks: Long = 0L
        private set

    internal val marketTicks: Long get() = config.ledger?.ticks ?: ticks

    public var phase: String = "Waiting"
        private set

    public var goal: String? = null
        internal set

    internal val name = agent.body.player.scoreboardName
    internal val role get() = config.party.role
    private val scope = TickScope(agent.logger)
    private val dangers = Dangers()
    private var job: Job? = null
    private var hasNews = false
    private var savedAt = 0L
    private val restingUntil = HashMap<String, Long>()
    private val done = HashMap<String, Int>()
    private val counts = EnumMap<Stat, Int>(Stat::class.java)
    internal var isHit = false
    internal var graveTries = 0

    /**
     * The host's senses with what the server told the bot since.
     */
    public val senses: Senses = LiveSenses(this, hostSenses)

    internal val bases = Bases(this)
    internal val trader = Trader(this)
    internal val farming = Farming(this)
    internal val defense = Defense(this)
    internal val team = Team(this)
    internal val shulkers = ShulkerCatalog()

    /**
     * The market as far as the bot knows it.
     */
    public val economy: Economy? get() = senses.economy

    /**
     * The bot's own auctions and orders.
     */
    public val auctions: AuctionBook get() = trader.book

    public val stash: StashState get() = bases.here

    /**
     * Where the bot works: its base, or where it stands without one.
     */
    public val center: BlockPos get() = bases.home ?: agent.body.player.blockPosition()

    /**
     * Whether a running task has to stop, as in a fight.
     */
    public val abort: BooleanSupplier = BooleanSupplier {
        isHit || senses.isCombatTagged || !agent.body.player.isAlive || bases.isEvacuating
    }

    /**
     * How much the task or station named [task] got done.
     */
    public fun done(task: String): Int = done[task] ?: 0

    internal val doneTasks: Map<String, Int> get() = done.toMap()

    public fun count(stat: Stat): Int = counts[stat] ?: 0

    @JvmOverloads
    public fun record(stat: Stat, amount: Int = 1) {
        if (amount <= 0) return
        counts.merge(stat, amount, Int::plus)
        hasNews = true
    }

    /**
     * Keeps the task named [task] from running for [ticks].
     */
    public fun rest(task: String, ticks: Int) {
        restingUntil[task] = this.ticks + ticks
    }

    public fun isResting(task: String): Boolean = ticks < (restingUntil[task] ?: 0L)

    internal fun tick() {
        ticks++
        config.ledger?.tick(name)
        val player = agent.body.player
        if (senses.state != RoundState.PLAYING || senses.isSpectator) {
            dropJob()
            return enterPhase("Waiting")
        }
        if (!player.isAlive || player.isDeadOrDying) {
            dropJob()
            agent.body.respawn()
            return
        }
        trader.report()
        if (bases.enteredDimension() || ticks - savedAt >= options.saveIntervalTicks) save()
        team.tick()
        bases.checkForRaid()
        if (!defense.tick() && !avoidDangers() && !isBusy) startTask()
        scope.tick()
    }

    internal val isBusy: Boolean get() = job?.isActive == true

    private fun avoidDangers(): Boolean {
        if (farming.isHunting()) return false
        val isSheltered = agent.isShutIn()
        if (!dangers.tick(agent, isSheltered)) return false
        if (!isSheltered) dropJob()
        enterPhase("Dangers")
        return true
    }

    private fun startTask() {
        isHit = false
        val task = config.tasks.firstOrNull {
            role in it.roles && !isResting(it.name) && it.canUse(this)
        }
        if (task == null) start("Idle") { waitTicks(10) } else start(task.name) { run(task) }
    }

    private suspend fun run(task: Task) {
        val amount = task.run(this)
        if (amount > 0) {
            done.merge(task.name, amount, Int::plus)
            hasNews = true
        } else {
            rest(task.name, task.retryTicks)
        }
        if (hasNews) save()
    }

    internal fun start(phase: String, block: suspend () -> Unit) {
        dropJob()
        enterPhase(phase)
        job = scope.launch { block() }
    }

    internal fun dropJob() {
        job?.cancel()
        job = null
    }

    internal fun enterPhase(next: String, goal: String? = next) {
        this.goal = goal
        if (phase == next) return
        phase = next
        agent.listener.phase(next)
    }

    internal fun onEvent(event: ServerEvent) {
        record(Stat.SERVER_EVENTS)
        trader.onEvent(event)
        defense.onEvent(event)
        config.tasks.forEach { it.onEvent(this, event) }
        team.onEvent(event)
    }

    internal fun damaged(source: Entity?) {
        isHit = true
        if (source is Player) defense.attackedBy(source)
    }

    internal fun stop() {
        save()
        dropJob()
        agent.skills.fight?.disengage()
        scope.cancel()
    }

    private fun save() {
        hasNews = false
        savedAt = ticks
        save(snapshot())
    }

    internal fun snapshot(): SmpSnapshot = SmpSnapshot(
        bases = bases.snapshot(),
        auctions = trader.book.snapshot(),
        market = trader.market.snapshot(),
        farmYields = farming.ranker.snapshot(),
        shulkers = shulkers.snapshot(),
        ticks = ticks,
    )

    internal fun restore(snapshot: SmpSnapshot) {
        ticks = maxOf(ticks, snapshot.ticks)
        savedAt = ticks
        bases.restore(snapshot.bases)
        trader.book.restore(snapshot.auctions)
        trader.market.restore(snapshot.market)
        farming.ranker.restore(snapshot.farmYields)
        shulkers.restore(snapshot.shulkers)
    }
}
