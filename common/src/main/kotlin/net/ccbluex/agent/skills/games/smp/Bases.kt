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
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.build.isPlaced

/**
 * The bases of a bot, one per dimension, and the places it gave up because others found them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class BasesSnapshot @JvmOverloads constructor(
    public val stashes: Map<String, StashState> = emptyMap(),
    public val serverHome: BlockPos? = null,
    public val landing: BlockPos? = null,
    public val isBuilt: Boolean = false,
    public val compromised: Set<BlockPos> = emptySet(),
)

/**
 * @agent claude-opus-5-6
 */
internal class Bases(private val session: Session) {
    private val agent = session.agent
    private val senses = session.senses
    private val stashes = LinkedHashMap<String, StashState>()
    private val compromised = LinkedHashSet<BlockPos>()
    private var homeDimension = session.config.stash.dimensionId
    private var lastDimension = dimension
    var landing: BlockPos? = null
    var isEvacuating = false
        private set
    var failedExits = 0
    var isBuilt = false
        private set

    init {
        if (session.config.stash.isPlaced) settle(session.config.stash)
    }

    val dimension: String get() = agent.body.level.dimension()

    val here: StashState get() = stashes[dimension] ?: StashState(dimensionId = dimension)

    val home: BlockPos? get() = here.home ?: senses.serverHome?.takeIf { homeDimension == dimension }

    /**
     * The chest the whole team uses, or the bot's own.
     */
    val teamChest: BlockPos? get() = session.config.party.sharedChest ?: here.chest

    fun enteredDimension(): Boolean = (lastDimension != dimension).also { lastDimension = dimension }

    fun settle(stash: StashState) {
        stashes[stash.dimensionId] = stash
        homeDimension = stash.dimensionId
        isBuilt = isBuilt || stash.home != null && (stash.isSealed || stash.chest != null)
    }

    fun stashed(items: Int) {
        session.record(Stat.ITEMS_STASHED, items)
        val stash = here
        if (stash.isPlaced) stashes[dimension] = stash.copy(stashedItems = stash.stashedItems + items)
    }

    fun evacuate(reason: String) {
        if (isEvacuating) return
        isEvacuating = true
        session.dropJob()
        session.goal = reason
    }

    fun moved(to: StashState?) {
        if (to != null) {
            compromised += listOfNotNull(home, here.chest)
            settle(to)
        }
        isEvacuating = false
    }

    fun checkForRaid() {
        val stash = here
        if (isEvacuating || home == null || !isBuilt && stash.chest == null && !stash.isSealed) return
        session.raidOn(stash)?.let { evacuate(it.name) }
    }

    fun snapshot() =
        BasesSnapshot(stashes.toMap(), senses.serverHome ?: here.home, landing, isBuilt, compromised.toSet())

    fun restore(snapshot: BasesSnapshot) {
        snapshot.stashes.values.forEach(::settle)
        landing = snapshot.landing
        isBuilt = isBuilt || snapshot.isBuilt
        compromised += snapshot.compromised
        if (senses.serverHome == null) snapshot.serverHome?.let(senses::onHomeSet)
    }
}
