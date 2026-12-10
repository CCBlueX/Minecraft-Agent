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

package net.ccbluex.agent.skills.games.skywars

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.fight.Outnumbered
import net.ccbluex.agent.skills.fight.Targets
import net.ccbluex.agent.skills.games.Progress
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.syncChests
import net.ccbluex.agent.skills.gear.WeaponMemory
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.Locale
import java.util.Random

/**
 * One round of [SkyWars] for one agent: waiting in the cage, then every tick fighting whoever is a threat or waiting at
 * its bridge end for an enemy coming over a bridge, else working on the plan the last decision picked, which runs as
 * suspend code on [scope].
 *
 * From LiquidBounce: [GameBotSkyWars.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotSkyWars.kt#L146-L153)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Round(val agent: Agent, val senses: Senses, options: Options) {

    val scope = TickScope(agent.logger)
    val targets = Targets(senses)
    val outnumbered = Outnumbered(targets)
    val weapons = WeaponMemory()
    val crossing = options.flight?.let { Crossing(it, options) }
    val random = Random()
    val progress = Progress()
    private val cage = Cage()
    internal val threats = Threats(this)
    val approaches = Approaches()

    /**
     * Ticks after the cages open before it moves, and the ticks it holds a spot at most over the round.
     */
    private val lootDelay = random.nextInt(LOOT_DELAY_MIN, LOOT_DELAY_MAX + 1)
    val holdTicks = random.nextInt(HOLD_MIN, HOLD_MAX + 1)

    /**
     * How long after a real player closed a chest it takes what they left.
     */
    val leftoverDelay = random.nextInt(LEFTOVER_MIN, LEFTOVER_MAX + 1)

    var phase = "Waiting"
    private var announced = phase
    var goal: String? = null
    var ticks = 0L
        private set

    /**
     * The own island's ground: the spawn at first, once the cage dropped the ground under it.
     */
    var island: Vec3 = Vec3.ZERO
        private set
    private var spawn: Vec3 = Vec3.ZERO
    private var islandSettled = false
    var startedAt = -1L
        private set
    private var lootAt = 0L

    var plan: Plan? = null
        private set
    private var job: Job? = null
    var decideAt = 0L

    /**
     * Targets given up on until when: entities by id, places and chests by block.
     */
    val avoided = HashMap<Any, Long>()
    val unreachable = HashSet<BlockPos>()

    /**
     * The chests left to a real player standing close by, until when.
     */
    val firstPick = HashMap<BlockPos, Long>()

    /**
     * When the first chest left to a real player comes free, as of the last decision.
     */
    var chestFreeAt = Long.MAX_VALUE

    /**
     * The chest the plan heads for or loots now.
     */
    var chest: BlockPos? = null
    var openedAny = false
    var heldTicks = 0
    var pearlAt = 0L
    var dugCount = 0
    var middleGround: Vec3? = null
    private var refills = 0
    internal var engaged: Entity? = null
    private var terrainTick = -1L
    private var terrainOfTick: Terrain? = null

    val player: Player
        get() = agent.body.player

    /**
     * The blocks around, read once a tick.
     */
    val terrain: Terrain
        get() {
            val cached = terrainOfTick
            if (cached != null && terrainTick == ticks) return cached
            return Terrain.live(agent.body.level).also {
                terrainOfTick = it
                terrainTick = ticks
            }
        }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun tick() {
        ticks++
        if (!isPlayingRound()) return
        senseRound()
        if (crossing?.isFlying == true) {
            if (job?.isActive == true) scope.tick() else crossing.land(agent, terrain, ticks)
            return
        }
        if (agent.skills.voidRescue?.isRescuing == true) {
            enterPhase("Rescuing")
            return
        }
        if (!tickCombat()) tickPlan()
    }

    private fun isPlayingRound(): Boolean {
        if (senses.isSpectator || senses.state == RoundState.ENDED) {
            enterPhase(if (senses.isSpectator) "Out" else "Round over")
            dropPlan()
            return false
        }
        if (senses.ownSpawn == null) cage.tick(player)
        if (senses.state != RoundState.PLAYING && !cage.dropped) {
            enterPhase(if (senses.state == RoundState.COUNTDOWN || cage.position != null) "Caged" else "Waiting")
            goal = null
            return false
        }
        if (startedAt < 0) start()
        return true
    }

    private fun senseRound() {
        settleIsland()
        if (ticks % SYNC_TICKS == 0L) {
            val nextRefills = agent.syncChests(senses.chests, senses.refills, refills, senses.secondsToRefill)
            if (nextRefills > refills) {
                refills = nextRefills
                unreachable.clear()
            }
        }
        targets.tick(agent)
        outnumbered.tick(agent)
        targets.around().forEach(weapons::remember)
        if (ticks % Approaches.TICKS == 0L) {
            approaches.sample(enemies().associate { it.id to it.position().horizontalDistanceTo(island) })
        }
    }

    private fun tickPlan() {
        release()
        if (ticks < lootAt) {
            enterPhase("Waiting to loot")
            goal = null
            return
        }
        if (agent.skills.loot?.isLooting != true && (plan == null || ticks >= decideAt || job?.isActive != true)) {
            decide()
        }
        scope.tick()
    }

    fun damaged(attacker: Entity?) {
        targets.damaged(attacker)
    }

    fun stop() {
        dropPlan()
        release()
        crossing?.stop(agent, "stopped", ticks)
        outnumbered.stop()
        scope.cancel()
        weapons.clear()
    }

    private fun start() {
        startedAt = ticks
        lootAt = ticks + lootDelay
        spawn = senses.ownSpawn ?: cage.position ?: player.position()
        island = spawn
        enterPhase("Playing")
    }

    /**
     * A cage hangs above its island, so the spawn is not the island's ground. Once the agent stands on the ground
     * below the spawn or clears the cage, the island is the ground under it.
     *
     * @agent claude-sonnet-5-5
     * @agent gemini-4-neon
     */
    private fun settleIsland() {
        if (islandSettled || !player.onGround()) return
        val settled = player.y < spawn.y - ISLAND_DROP ||
            cage.dropped ||
            player.position().horizontalDistanceTo(spawn) > SETTLE_HORIZONTAL ||
            ticks - startedAt >= SETTLE_TICKS
        if (!settled) return
        islandSettled = true
        island = terrain.islandGround(spawn) ?: player.position()
    }

    internal fun enterPhase(next: String) {
        phase = next
        if (announced != next) {
            announced = next
            agent.listener.phase(next)
        }
    }

    private fun decide() {
        if (job?.isActive == true && isBridging()) {
            decideAt = ticks + BRIDGE_RECHECK
            return
        }
        decideAt = ticks + DECIDE_TICKS + random.nextInt(DECIDE_SPREAD)
        avoided.values.removeIf { it <= ticks }
        threats.forgetStalled()
        chestFreeAt = Long.MAX_VALUE
        val options = Plans.score(situation(), agent.personality)
        decideAt = minOf(decideAt, chestFreeAt)
        val current = plan
        val best = Plans.pick(options, current, agent.personality.whim, random, chestUnderway = chest != null)
        plan = best
        if (best.same(current) && job?.isActive == true) return

        val resumed = best.same(current)
        job?.cancel()
        progress.reset()
        chest = null
        if (!resumed) agent.decide(best.activity.name.lowercase(Locale.ROOT), best.score, best.reason)
        enterPhase(best.activity.label)
        job = scope.launch {
            val avoid = act(best)
            if (best.same(plan)) finish(avoid)
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun isBridging(): Boolean =
        agent.navigator.isBuilding || (player.onGround() && player.isCrouching) || isOnNarrowBridge()

    /**
     * Drops the plan, leaving [avoid] alone for a while when it could not be got to.
     */
    private fun finish(avoid: Any?) {
        if (avoid != null) avoided[avoid] = ticks + AVOID_TICKS
        plan = null
        chest = null
        decideAt = ticks
        progress.reset()
    }

    internal fun dropPlan() {
        job?.cancel()
        job = null
        chest = null
        crossing?.stop(agent, "plan dropped", ticks)
    }

    fun isAvoided(key: Any): Boolean = (avoided[key] ?: return false) > ticks

    fun enemies(): List<Player> = targets.around().filter { it.isAlive && !it.isSpectator }

    fun teammates(): List<Player> = agent.body.players().filter {
        it !== player && it.isAlive && !it.isSpectator && senses.isTeammate(it)
    }

    companion object {
        const val DECIDE_TICKS = 30
        const val DECIDE_SPREAD = 20
        const val BRIDGE_RECHECK = 5
        const val AVOID_TICKS = 400
        const val SYNC_TICKS = 20
        const val RETREAT_RADIUS = 1.0
        const val ISLAND_DROP = 1.0
        const val SETTLE_HORIZONTAL = 1.5
        const val SETTLE_TICKS = 40
        const val LOOT_DELAY_MIN = 5
        const val LOOT_DELAY_MAX = 25
        const val HOLD_MIN = 300
        const val HOLD_MAX = 1200
        const val LEFTOVER_MIN = 40
        const val LEFTOVER_MAX = 80
        const val END_WITHIN = 0.8
    }
}
