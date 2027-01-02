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

package net.ccbluex.agent.skills.games.bedwars

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.shop.Catalogue
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Wishes
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import org.slf4j.LoggerFactory
import java.util.EnumMap
import java.util.Random

/**
 * The activities a Bed Wars agent takes up and carries out. Every two seconds or so it weighs what it could do by
 * the state of the round, its traits and what its teammates already do, and goes on with the best of it: the chosen
 * activity runs as suspend code on [scope] until it has nothing left to do or a new choice cancels it. Enemies close
 * by or at the bed pre-empt it every tick, which holds the running activity where it is.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Activities(
    val game: BedWars,
    val agent: Agent,
    val senses: Senses,
    val match: Match,
    val strategy: Strategy,
    private val callouts: Callouts,
    val random: Random,
) {

    private var currentTeam: BedWarsTeam? = null
    private var currentPlan: TeamPlan? = null

    val team: BedWarsTeam
        get() = checkNotNull(currentTeam)

    val plan: TeamPlan
        get() = checkNotNull(currentPlan)

    val traits: Traits = Traits.of(agent.personality, agent.skillLevel, strategy)

    val self: Player
        get() = agent.body.player

    val level: Level
        get() = agent.body.level

    val scope = TickScope(LoggerFactory.getLogger("Agent/BedWars"))

    private var job: Job? = null
    private var landing: Job? = null
    private var tickTerrain: Terrain? = null

    var tick = 0L
    var goal: String? = "Waiting"
    var activity: Activity? = null

    var intruder: Player? = null
    private var intruderAlert = 0
    private var thinkAt = 0L
    private var committedUntil = 0L
    private val taste = EnumMap<Activity, Double>(Activity::class.java)
    private var joined = false

    private var finished: Activity? = null
    private var finishedUntil = 0L

    private var backFromRespawn = true
    var restocking = true

    var engaged = false
    var fighting = false

    val threats = Threats(senses)
    val travel = Travel()
    val wayHome = WayHome()
    internal val marooned = Marooned()
    internal val standoff = Standoff()

    var rushing: String? = null
    var setOut = false
    var rushWool = 0
    var rushWoolFor: String? = null
    var rushWoolBed: BlockPos? = null
    val avoided = HashMap<String, Long>()
    var hunting: String? = null
    val blindSides = HashMap<String, Int>()
    val scouted = ArrayList<Vec3>()
    val breakingTicks = HashMap<String, Int>()
    var huntAgainAt = 0L

    val oreAgainAt = EnumMap<Currency, Long>(Currency::class.java)

    var placeAt = 0L
    val skipped = HashMap<BlockPos, Long>()
    val failures = HashMap<BlockPos, Int>()
    var digging: BlockPos? = null
    var diggingHotbar = -1
    var diggingSince = 0L
    val unbreakable = HashSet<BlockPos>()

    var wishes: Wishes? = null
    var wishesFor: Catalogue? = null
    var purchasing: String? = null
    val shopVisits = ShopVisits()
    var chestAgainAt = 0L

    private var chatAt = -CHAT_TICKS.toLong()
    private val said = HashMap<Callout, Long>()

    init {
        for (each in Activity.entries) taste[each] = random.nextGaussian() * 0.08
        agent.navigator.options =
            agent.navigator.options.copy(breakableBlocks = BreakableBlocks { isCoverBlock(it.block) })
    }

    fun tick() {
        tick++
        tickTerrain = null
        fighting = false
        if (isRoundReady()) tickActive()
        if (!fighting) stand()
    }

    /**
     * @agent gemini-4-neon
     */
    private fun isRoundReady(): Boolean {
        if (senses.state != RoundState.PLAYING) {
            idle("Waiting")
            return false
        }
        if (!joined) {
            match.join(game)
            joined = true
        }
        val ownTeam = senses.ownTeam
        if (senses.isSpectator || senses.isRespawning || ownTeam == null || !self.isAlive) {
            handleOut(ownTeam)
            return false
        }
        currentTeam = ownTeam
        currentPlan = match.plan(ownTeam.name).also { teamPlan ->
            ownTeam.bed?.let { bed -> teamPlan.locate(level, bed, senses::canPlace) }
        }
        if (isLanding()) return false
        val settling = ownTeam.bed == null || senses.matchSeconds < 3
        if (activity == null && senses.matchSeconds < FIND_BED_SECONDS && settling) {
            goal = "Looking for the bed"
            return false
        }
        return true
    }

    private fun handleOut(ownTeam: BedWarsTeam?) {
        val respawning = senses.isRespawning && ownTeam != null
        if (!respawning) currentPlan?.leave(game)
        if (activity == Activity.RUSH) rushing?.let { avoided[it] = tick + RUSH_DEATH_TICKS }
        if (activity == Activity.HUNT) hunting?.let { standoff.ignore(it, tick + RUSH_DEATH_TICKS) }
        if (respawning) {
            backFromRespawn = true
            restocking = true
        }
        idle(if (respawning) "Respawning" else "Out of the game")
    }

    /**
     * @agent gemini-4-neon
     */
    private fun tickActive() {
        if (agent.skills.voidRescue?.isRescuing == true) {
            stopDigging()
            stand()
            plan.bridge(game, null)
            goal = "Recovering from the void"
            return
        }
        if (tick % Threats.APPROACH_TICKS == 0L) threats.trackApproach(self, team)
        val intruder = threats.intruder(self, team, tick)
        val alert = when {
            intruder == null -> 0
            intruder.position().distanceTo(threats.base(team)) < GUARD_RANGE -> 2
            else -> 1
        }
        if (alert > intruderAlert) alarm()
        intruderAlert = alert
        this.intruder = intruder

        val guardsBed = team.isBedAlive && (activity == Activity.DEFEND || isOnIsland())
        val enemy = threats.threat(self, team, guardsBed, terrain(), tick)?.takeUnless(::isIgnored)
        if (enemy != null && agent.skills.fight != null) {
            fight(enemy)
            return
        }
        if (purchasing != null) {
            if (agent.skills.shop?.isBuying == true) return
            bought()
        }
        if (activity == null || job?.isActive != true || tick >= thinkAt) think()
        if (marooned.check(this)) {
            marooned.letGo(this)
            return
        }
        scope.tick()
    }

    private fun isLanding(): Boolean {
        if (backFromRespawn) {
            backFromRespawn = false
            landing = scope.launch {
                waitTicks(MIN_RESPAWN_TICKS)
                while (!self.onGround()) waitTicks(1)
            }
        }
        if (landing?.isActive != true) return false
        goal = "Respawning"
        scope.tick()
        return landing?.isActive == true
    }

    fun rethink() {
        thinkAt = tick
    }

    fun terrain(): Terrain = tickTerrain ?: Terrain.live(level).also { tickTerrain = it }

    private fun idle(text: String) {
        goal = text
        marooned.reset(agent)
        cancel()
        activity = null
        purchasing = null
        intruder = null
        intruderAlert = 0
        threats.forget()
        stand()
        setOut = false
    }

    fun cancel() {
        job?.cancel()
        job = null
        travel.forget()
        stopDigging()
        currentPlan?.bridge(game, null)
    }

    fun stop() {
        idle("Waiting")
        landing?.cancel()
        scope.cancel()
        match.leave(game)
        joined = false
    }

    fun damaged(attacker: Entity?) {
        if (attacker is Player) standoff.unignore(attacker.scoreboardName)
        threats.damaged(attacker, tick)
    }

    private fun think() {
        thinkAt = tick + THINK_TICKS + random.nextInt(THINK_SPREAD) - (traits.skill * 15).toInt()
        val scores = scores(facts(intruder), traits)
        val committed = job?.isActive == true && tick < committedUntil
        val (best, score) =
            choose(scores, taste, traits, activity, finished.takeIf { tick < finishedUntil }, committed, random)
        if (best != activity || job?.isActive != true) {
            if (best != activity) {
                agent.logger.debug("Scores {}", scores)
                agent.decide(best.name, score, "think")
                agent.listener.phase(best.name)
                announce(best)
            }
            activity = best
            committedUntil = tick + COMMIT_TICKS
            cancel()
            job = scope.launch {
                carryOut(best)
                if (activity == best) {
                    finished = best
                    finishedUntil = tick + FINISHED_TICKS
                    thinkAt = tick + 1
                }
            }
        }
        if (best == Activity.RUSH) rushing = rushTarget()?.name
        plan.doing(game, best, if (best == Activity.RUSH) rushing else null)
    }

    /**
     * Carries the activity out until there is nothing left to do in it, after the wool of a respawn unless defending.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private suspend fun carryOut(activity: Activity) {
        if (restocking && activity != Activity.DEFEND && intruder == null) {
            restock()
        }
        when (activity) {
            Activity.COVER -> cover()
            Activity.DEFEND -> defend()
            Activity.GEAR -> gear()
            Activity.GATHER -> gatherUp()
            Activity.DIAMONDS -> ore(Currency.DIAMOND)
            Activity.EMERALDS -> ore(Currency.EMERALD)
            Activity.UPGRADE -> upgrade()
            Activity.RUSH -> rush()
            Activity.HUNT -> hunt()
            Activity.HELP -> help()
        }
    }

    private fun announce(activity: Activity) {
        when (activity) {
            Activity.COVER -> say(Callout.CoveringBed)
            Activity.DIAMONDS -> say(Callout.GettingDiamonds)
            Activity.EMERALDS -> say(Callout.GettingEmeralds)
            Activity.HELP -> say(Callout.ComingToHelp)
            else -> Unit
        }
    }

    fun isStandoff(enemy: Player): Boolean = standoff.isStandoff(this, enemy)

    fun isIgnored(enemy: Player): Boolean = standoff.isIgnored(self, enemy, tick)

    fun bedDestroyed(teamName: String, breaker: Player?) {
        if (currentTeam == null) return
        if (breaker != null && breaker === self) {
            say(Callout.BrokeBed(teamName))
        } else if (teamName == team.name && (activity == Activity.COVER || activity == Activity.DEFEND)) {
            say(Callout.BedLost)
        }
        alarm()
    }

    private fun alarm() {
        thinkAt = tick
        committedUntil = tick
    }

    fun say(callout: Callout) {
        if (tick - chatAt < CHAT_TICKS || tick - (said[callout] ?: -REPEAT_TICKS.toLong()) < REPEAT_TICKS) return
        chatAt = tick
        said[callout] = tick
        callouts.say(callout)
    }

    companion object {
        const val THINK_TICKS = 40
        private const val THINK_SPREAD = 20
        const val FINISHED_TICKS = 60
        const val COMMIT_TICKS = 200
        const val MIN_RESPAWN_TICKS = 20
        private const val FIND_BED_SECONDS = 6
        const val RUSH_DEATH_TICKS = 1800L
        const val ISLAND = 10
        const val CHAT_TICKS = 240
        const val REPEAT_TICKS = 900
        const val STANDOFF_TICKS = 100
        const val IGNORE_TICKS = 600L
    }
}
