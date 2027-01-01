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

package net.ccbluex.agent.skills.maps

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Player
import java.util.Locale

/**
 * The steps that move a map's story on: follows the ones [map] knows, else tries what the map offers and keeps what
 * led somewhere. Something tried only counts once the player got somewhere new after it (a teleport, gear, an
 * effect it never had): a switch that only talks, such as a music test, is never learnt. Switches that turn
 * something off are turned back on and left alone.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal class Story(
    private val play: MapPlay,
    private val maps: KnownMaps,
    private val changes: Changes,
    private val report: (String) -> Unit,
    private val leads: Leads = Leads(),
) {

    var map: KnownMap? = null

    /**
     * What was tried and had an effect since the player last got somewhere new.
     */
    private val pending = ArrayList<Pending>()

    /**
     * Tick the player last got somewhere new.
     */
    var committedAt = 0
        private set
    private var next = 0
    private var resumed = false
    private val failures = HashMap<Int, Int>()
    private var lastLeadTick = 0
    private var lastTried: Vec3? = null

    /**
     * Notes what the player sees this tick.
     */
    fun observe(player: Player) {
        leads.observe(player, changes.ticks)
    }

    /**
     * A chat line: part of the scene the last person or entity button that answered started, if it started one.
     * Switches and zones only click; a scene runs on past them, and past someone else still talking.
     */
    fun heard() {
        val interactive = setOf(Leads.Lead.Kind.USE_ENTITY.label, Leads.Lead.Kind.WALK_UP.label)
        pending.lastOrNull { it.action in interactive }?.let { it.lines++ }
    }

    /**
     * Does the next thing: the known step from here, else one lead.
     */
    suspend fun advance(agent: Agent, player: Player) {
        commitIfProgressed(player)
        val step = knownStep(player)
        if (step == null || !replay(agent, player, step)) explore(agent, player)
        commitIfProgressed(player)
    }

    /**
     * Keeps the step the player got somewhere new after, as by a teleport, with the steps it followed on (one that
     * turned on what it went for, as a button the teleporter it stepped into) and the scenes the way on waited for,
     * as a briefing that opens a door when it ends. Everything else tried is noise: a switch that only answers in
     * chat, a lever that does nothing.
     */
    fun commitIfProgressed(player: Player) {
        val progress = changes.since(committedAt).filter { it.kind in PROGRESS }
        if (progress.isEmpty()) return
        val map = map
        committedAt = changes.ticks
        failures.clear()
        leads.progressed()
        val kept = Pending.keep(pending)
        val noise = pending.size - kept.size
        pending.clear()
        if (map == null || kept.isEmpty()) {
            return
        }
        val stepList = progress.joinToString { "${it.kind.label} ${it.detail}" }
        report("map progress: $stepList, keeping ${kept.size} step(s), dropping $noise")
        var from = map.steps.size.coerceAtMost(next)
        for (done in kept) {
            val step = KnownMap.Step(done.action, done.at, done.target, done.entity, done.effect, null, done.seconds)
            val same = map.steps.indexOfFirst { it.action == step.action && it.target.near(step.target) }
            if (same >= 0) {
                from = same + 1
                continue
            }
            map.steps.add(from++, step)
            val where = step.target?.let(::describe)
            val entityName = step.entity ?: ""
            report("map step $from/${map.steps.size} learnt: ${step.action} $entityName at $where (${step.effect})")
        }
        next = from
        play.landmark(map, player)
        maps.save(map)
    }

    /**
     * The known step to do now: the next one in order, wherever it is; when taken up, as after a restart, the one
     * nearest the player. A step that failed twice is taken as done, as one a restart came after.
     */
    private fun knownStep(player: Player): KnownMap.Step? {
        val steps = map?.steps ?: return null
        if (!resumed) {
            resumed = true
            val position = player.position()
            fun distance(index: Int) = steps[index].at.toVec3().distanceTo(position)
            next = steps.indices.filter { distance(it) < RESUME_RANGE }.minByOrNull(::distance) ?: steps.size
        }
        while (next < steps.size && (failures[next] ?: 0) >= MAX_FAILURES) next++
        return steps.getOrNull(next)
    }

    /**
     * Does [step] as learnt; true once it had its effect again.
     *
     * @agent gemini-4-neon
     */
    private suspend fun replay(agent: Agent, player: Player, step: KnownMap.Step): Boolean {
        val index = next
        val target = (step.target ?: step.at).toVec3()
        play.show("Step ${index + 1}: ${step.action}", describe(step.target ?: step.at))
        val targetAt = describe(step.target ?: step.at)
        report("map step ${index + 1}/${map?.steps?.size} replay ${step.action} ${step.entity ?: ""} at $targetAt")
        val startTick = changes.ticks
        val mark = changes.mark()
        val lead = when (step.action) {
            Leads.Lead.Kind.USE_ENTITY.label -> player.level().entitiesNear(target, SAME_PLACE)
                .filter { Leads.typeOf(it) == step.entity && it.position().distanceTo(target) < SAME_PLACE }
                .minByOrNull { it.position().distanceTo(target) }
                ?.let { Leads.Lead(Leads.Lead.Kind.USE_ENTITY, it.uuid, it.position(), it, null, false) }
            Leads.Lead.Kind.USE_BLOCK.label -> BlockPos.containing(target).let {
                Leads.Lead(Leads.Lead.Kind.USE_BLOCK, it, target, null, it, false)
            }
            Leads.Lead.Kind.STEP_INTO.label -> Leads.Lead(Leads.Lead.Kind.STEP_INTO, target, target, null, null, false)
            else -> Leads.Lead(Leads.Lead.Kind.WALK_UP, target, target, null, null, false)
        }
        if (lead == null || !act(agent, player, lead)) {
            if (!changes.isTalking) failures.merge(index, 1, Int::plus)
            report("map step ${index + 1} not reached, waiting")
            play.show("Waiting", null)
            waitTicks(REPLAY_RETRY_TICKS)
            return true
        }
        val wanted = Changes.Kind.entries.filter { it.label in step.effect }.toSet()
        val limit = maxOf((step.seconds * 2 * TICKS_PER_SECOND).toInt(), MIN_EFFECT_TICKS)
        fun done() = changes.since(mark).any { it.kind in wanted } || play.isFalling(player)
        tickUntil { ticks -> done() || ticks >= limit && !changes.isTalking }
        if (!done()) {
            failures.merge(index, 1, Int::plus)
            report("map step ${index + 1} had no effect")
            return false
        }
        val seconds = (changes.ticks - startTick) / TICKS_PER_SECOND.toDouble()
        report("map step ${index + 1} done after ${"%.1f".format(Locale.ROOT, seconds)}s (known): ${step.effect}")
        next = index + 1
        committedAt = changes.ticks
        return true
    }

    /**
     * @agent gemini-4-neon
     */
    private suspend fun explore(agent: Agent, player: Player) {
        val now = changes.ticks
        if (!player.onGround() && !player.isFallFlying && !play.isFalling(player) && !player.isInWater) {
            play.show("Riding", null)
            waitTicks(IDLE_TICKS)
            return
        }
        val signs = Fingerprint.signs(player.level(), player.blockPosition(), SIGN_RANGE)
        val lead = leads.best(player, changes, signs, now, lastTried)
        if (lead == null) {
            handleNoLead(agent, player, now)
            return
        }
        tryLead(agent, player, lead, now)
    }

    private suspend fun handleNoLead(agent: Agent, player: Player, now: Int) {
        val isWatching = changes.isTalking || player.activeEffects.isNotEmpty() && !player.onGround()
        play.show(if (isWatching) "Watching the scene" else "Waiting", null)
        waitTicks(IDLE_TICKS)
        val urged = changes.recentChat(HINT_TICKS).any(EXPLORE::containsMatchIn)
        if (!urged && (changes.isTalking || now - lastLeadTick <= RETRY_ALL_TICKS)) return
        lastLeadTick = now
        val opened = changes.removed
            .filter { it.position.distanceTo(player.position()) < SIGN_RANGE }
            .map { describe(it.position) }
        val suffix = if (opened.isEmpty()) "" else ", opened lately: ${opened.joinToString(" ")}"
        report("map nothing left to try$suffix")
        leads.retry()
        wander(agent, player)
    }

    private suspend fun tryLead(agent: Agent, player: Player, lead: Leads.Lead, now: Int) {
        lastLeadTick = now
        val unlocked = leads.wasUnlocked(lead)
        play.show("Trying", lead.describe())
        report("map try ${lead.describe()}")
        val talking = changes.isTalking
        val mark = changes.mark()
        val reached = act(agent, player, lead)
        changes.since(mark).firstOrNull { it.kind == Changes.Kind.RETURNED }?.let { back ->
            report("map was sent back from ${describe(back.position)} on the way to ${lead.describe()}")
            leads.tried(lead, changes.ticks, worked = false)
            return
        }
        changes.since(mark).firstOrNull { it.kind == Changes.Kind.TELEPORT }?.let { teleport ->
            recordStepInto(lead, teleport, unlocked)
            return
        }
        if (!reached) {
            report("map could not reach ${lead.describe()}")
            leads.tried(lead, changes.ticks, worked = false, unreachable = true)
            return
        }
        handleLeadOutcome(
            agent = agent, player = player, lead = lead, mark = mark, talking = talking, unlocked = unlocked,
        )
    }

    private fun recordStepInto(lead: Leads.Lead, teleport: Changes.Event, unlocked: Boolean) {
        report("map walked into a place that sent the player on, at ${describe(teleport.position)}")
        leads.tried(lead, changes.ticks, worked = true)
        val at = KnownMap.Point.of(teleport.position)
        pending += Pending(
            Leads.Lead.Kind.STEP_INTO.label,
            at,
            at,
            null,
            Changes.Kind.TELEPORT.label,
            (teleport.tick - committedAt) / TICKS_PER_SECOND.toDouble(),
            follows = followsLast(lead, unlocked),
        )
    }

    private suspend fun handleLeadOutcome(
        agent: Agent,
        player: Player,
        lead: Leads.Lead,
        mark: Int,
        talking: Boolean,
        unlocked: Boolean,
    ) {
        tickUntil { ticks ->
            ticks >= EFFECT_TICKS || changes.since(mark).any { it.kind in PROGRESS } || play.isFalling(player)
        }
        val ignored = if (talking) setOf(Changes.Kind.CHAT) else emptySet()
        val effects = changes.since(mark, ignored).filter {
            lead.block == null || it.kind != Changes.Kind.SET || BlockPos.containing(it.position) != lead.block
        }
        if (player.isPassenger) {
            report("map ${lead.describe()} is a seat")
            leads.seat(lead)
            return
        }
        if (changes.recentChat(changes.ticks - mark).any(OFF::containsMatchIn)) {
            report("map ${lead.describe()} switched something off, switching it back on")
            leads.tried(lead, changes.ticks, worked = true)
            act(agent, player, lead)
            leads.avoid(lead)
            return
        }
        val fell = play.isFalling(player)
        leads.tried(lead, changes.ticks, worked = effects.isNotEmpty() || fell)
        if (effects.isEmpty() && !fell) return
        val details = effects.joinToString { "${it.kind.label} ${it.detail}" }
        report("map ${lead.describe()} did: $details${if (fell) " fall" else ""}")
        val labels = effects.map { it.kind.label } + listOfNotNull(Changes.Kind.GLIDE.label.takeIf { fell })
        pending += Pending(
            lead.kind.label,
            KnownMap.Point.of(player.position()),
            KnownMap.Point.of(lead.position),
            lead.entity?.let(Leads::typeOf),
            labels.joinToString(),
            (changes.ticks - committedAt) / TICKS_PER_SECOND.toDouble(),
            followsLast(lead, unlocked),
        )
    }

    /**
     * Whether [lead] came up or was unlocked by the last thing that had an effect, as a teleporter or room switch a
     * button or lever opened the way to.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun followsLast(lead: Leads.Lead, unlocked: Boolean) = (lead.isNew || unlocked) &&
        pending.lastOrNull()?.let {
            Changes.Kind.APPEARED.label in it.effect || Changes.Kind.REMOVED.label in it.effect
        } == true

    private suspend fun act(agent: Agent, player: Player, lead: Leads.Lead): Boolean {
        lastTried = lead.position
        return play.actOnLead(agent, player, lead)
    }

    private suspend fun wander(agent: Agent, player: Player) {
        play.wanderFrom(agent, player, changes, report)
    }

    private fun KnownMap.Point?.near(other: KnownMap.Point?) =
        this != null && other != null && toVec3().distanceTo(other.toVec3()) < SAME_PLACE

    private companion object {
        const val TICKS_PER_SECOND = 20
        val PROGRESS = setOf(Changes.Kind.TELEPORT, Changes.Kind.ARMOUR, Changes.Kind.EFFECT, Changes.Kind.GLIDE)
        val OFF = Regex("""(?i):\s*off\b|\b(disabled|turned off)\b""")
        val EXPLORE = Regex("""(?i)\b(explore|exploring|keep going|press on)\b""")
        const val HINT_TICKS = 40 * TICKS_PER_SECOND
        const val SIGN_RANGE = 24
        const val SAME_PLACE = 2.5
        const val RESUME_RANGE = 48.0
        const val MAX_FAILURES = 2
        const val REPLAY_RETRY_TICKS = 100
        const val MIN_EFFECT_TICKS = 15 * TICKS_PER_SECOND
        const val EFFECT_TICKS = 60
        const val IDLE_TICKS = 20
        const val RETRY_ALL_TICKS = 30 * TICKS_PER_SECOND

        fun describe(point: KnownMap.Point) = "${point.x.toInt()},${point.y.toInt()},${point.z.toInt()}"
        fun describe(pos: Vec3) = "${pos.x.toInt()},${pos.y.toInt()},${pos.z.toInt()}"
    }
}
