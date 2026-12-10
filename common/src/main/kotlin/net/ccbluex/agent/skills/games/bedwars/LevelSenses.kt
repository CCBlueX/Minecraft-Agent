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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.games.LevelRoundSenses
import net.ccbluex.agent.skills.games.LoadedBlocks
import net.ccbluex.agent.skills.games.RoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.centroidOrNull
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.DyeColor

/**
 * A Bed Wars round of a client: the team texts from [LevelSenses.Facts], the rest from the [level]. A team's bed is
 * the one of its color, or, where the beds' colors do not tell the teams apart as on 1.8 servers, the free bed
 * nearest to where the team was seen. Its island is the agent's spawn, where the agent stands after the teleport
 * from the waiting lobby, or the bed; its generator the iron or gold lying by the bed, the neutral generators the
 * diamonds and emeralds lying between the islands, its shopkeepers the entities the facts name near the island.
 * Blocks that appear while the round plays count as placed by players, as the server's block update packets tell:
 * a block set in the level can also be the client taking back its own prediction.
 *
 * The host calls [tick] every client tick and [blockUpdated] for every block the server's block update packets set.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class LevelSenses internal constructor(
    level: Level,
    private val facts: LevelSenses.Facts,
    private val blocks: LoadedBlocks,
) : LevelRoundSenses(level, facts), Senses {

    public constructor(level: Level, facts: Facts) : this(level, facts, LoadedBlocks.IN_CHUNKS)

    /**
     * What a client learns about a Bed Wars round from text; the level gives the beds, generators, shopkeepers and
     * players.
     *
     * @agent claude-sonnet-5-5
     */
    public interface Facts : RoundFacts {

        /**
         * The name of the agent's team; null while the text does not tell it, then the team with the agent as a
         * member counts.
         */
        public val ownTeamName: String?

        /**
         * Every team the text names, the own one included.
         */
        public val teams: List<TeamFacts>

        /**
         * Whether [entity] sells items, by its name or the hologram over it.
         */
        public fun isShopkeeper(entity: Entity): Boolean

        /**
         * Whether [entity] sells team upgrades.
         */
        public fun isUpgrader(entity: Entity): Boolean
    }

    private var ownTeamName: String? = null
    private var known: List<SeenTeam> = emptyList()

    /**
     * Where the agent first stood on its island this round: the own team's spawn.
     */
    private var home: Vec3? = null

    /**
     * The bed of each team, kept while it stands when the beds' colors do not tell the teams apart or while unloaded.
     */
    private var claimed: Map<String, BlockPos> = emptyMap()
    private val placed = HashSet<BlockPos>()
    private val spawns = HashMap<String, Vec3>()

    /**
     * Teams whose bed was seen: once its block is gone from a loaded chunk, it is broken whatever the text says yet.
     */
    private val seenBeds = HashSet<String>()
    private val islandGenerators = HashMap<Pair<String, Currency>, Generator>()
    private val neutralGenerators = ArrayList<Generator>()

    override val ownSpawn: Vec3?
        get() = home ?: super.ownSpawn

    override val ownTeam: BedWarsTeam?
        get() = ownTeamName?.let { name -> known.firstOrNull { it.name == name } }

    override val teams: List<BedWarsTeam>
        get() = known

    override var generators: List<Generator> = emptyList()
        private set

    override val isRespawning: Boolean
        get() = isSpectator && ownTeam?.isBedAlive == true

    override fun isRespawning(player: Player): Boolean = player.isSpectator && teamOf(player)?.isBedAlive == true

    override fun teamOf(player: Player): BedWarsTeam? = known.firstOrNull { player.scoreboardName in it.memberNames }

    override fun isTeammate(entity: Entity): Boolean {
        val own = ownTeam ?: return false
        return entity is Player && entity !== self && teamOf(entity) === own
    }

    override fun isPlayerPlaced(pos: BlockPos): Boolean = pos in placed

    /**
     * The server's word that [state] stands at [pos] now: block update packets and the blocks of section updates. One
     * that appears while the round plays was placed by someone.
     */
    public fun blockUpdated(pos: BlockPos, state: BlockState) {
        if (this.state != RoundState.PLAYING) {
            return
        }
        if (state.isAir) {
            placed -= pos
        } else {
            placed += pos.immutable()
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent claude-sonnet-5-5
     * @agent gemini-4-neon
     */
    override fun scan() {
        val me = self ?: return
        if (home == null && state == RoundState.PLAYING && !isSpectator && me.onGround()) {
            home = islandSpawn(super.ownSpawn, me.position(), matchSeconds)
        }
        val rows = facts.teams
        ownTeamName = facts.ownTeamName ?: rows.firstOrNull { me.scoreboardName in it.memberNames }?.name ?: ownTeamName
        val beds = blocks.find(level, me.blockPosition()) { it.`is`(BlockKind.BED) }.mapNotNull { pos ->
            level.getBlockState(pos).block.color?.let { it to pos }
        }
        val colors = beds.associate { (color, pos) -> pos to color }
        val members = rows.associate { row ->
            row.name to level.players().filter { it.scoreboardName in row.memberNames && it.isAlive && !it.isSpectator }
        }
        val teamColors = rows.associate { it.name to bedColors(it.color) }
        val byColor = colors.values.distinct().size > 1
        claimed = claimBeds(
            beds = beds.map { it.second },
            teams = rows.sortedByDescending { it.name == ownTeamName }.map { it.name },
            byColor = byColor,
            colored = { team, bed -> colors[bed] in teamColors.getValue(team) },
            seen = { team -> if (team == ownTeamName) ownSpawn else middleOf(members.getValue(team)) },
            claimed = claimed,
            isLoaded = level::isLoaded,
        )
        val own = rows.firstOrNull { it.name == ownTeamName }
        val isOwnBedKnown = own != null && (own.name in claimed || !own.isBedAlive)
        val guessed = if (byColor || !isOwnBedKnown) {
            emptyMap()
        } else {
            guessBeds(
                beds = beds.map { it.second },
                teams = rows.filter {
                    it.isBedAlive && it.name != ownTeamName && it.name !in claimed && it.name !in seenBeds
                }.map { it.name },
                claimed = claimed,
                from = ownSpawn,
            )
        }
        seenBeds += claimed.keys
        known = rows.map { seeTeam(it, members.getValue(it.name), claimed[it.name], guessed[it.name]) }
        seeGenerators()
    }

    private fun seeTeam(
        row: TeamFacts,
        members: List<Player>,
        confirmedBed: BlockPos?,
        guessedBed: BlockPos?,
    ): SeenTeam {
        val isOwn = row.name == ownTeamName
        val confirmedSpawn = (if (isOwn) ownSpawn else null) ?: confirmedBed?.let(Vec3::atBottomCenterOf)
        confirmedSpawn?.let { spawns[row.name] = it }
        val spawn = confirmedSpawn ?: spawns[row.name] ?: guessedBed?.let(Vec3::atBottomCenterOf)
        val bed = confirmedBed ?: guessedBed
        val alive = row.isBedAlive && (confirmedBed != null || row.name !in seenBeds)
        return SeenTeam(
            name = row.name,
            spawn = spawn ?: Vec3.ZERO,
            bed = bed,
            isBedAlive = alive,
            memberNames = row.memberNames,
            members = members,
            shopkeeper = spawn?.let { npcNear(it, facts::isShopkeeper) },
            upgrader = spawn?.let { npcNear(it, facts::isUpgrader) },
        )
    }

    /**
     * The iron and gold of an island drop by the own spawn, or by the bed where the spawn is not known yet, up to 16
     * blocks away; islands lie farther apart. A generator once seen stays known while its drops are picked up.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun seeGenerators() {
        val bases = ArrayList<AABB>()
        for (team in known) {
            val centers = listOfNotNull(
                if (team.name == ownTeamName) home else null,
                team.bed?.let { Vec3.atCenterOf(it) },
            )
            bases += centers.map { AABB.ofSize(it, 16.0, 12.0, 16.0) }
            for (currency in listOf(Currency.IRON, Currency.GOLD)) {
                centers.firstNotNullOfOrNull { center ->
                    items(AABB.ofSize(center, 32.0, 12.0, 32.0)) { it == currency }
                        .minByOrNull { it.distanceToSqr(center) }
                }?.let { islandGenerators[team.name to currency] = Generator(currency, it.position(), team.name) }
            }
        }
        val middle = if (spawns.size >= 2) spawns.values.centroidOrNull() else null
        if (middle != null) {
            val radius = spawns.values.maxOf { it.distanceTo(middle) } + 24.0
            val area = AABB.ofSize(middle, radius * 2, 128.0, radius * 2)
            for (item in items(area) { it == Currency.DIAMOND || it == Currency.EMERALD }) {
                val resource = Currency.of(item.item.item) ?: continue
                val at = item.position()
                if (bases.none { it.contains(at) } && neutralGenerators.none {
                        it.resource == resource && it.position.distanceToSqr(at) <= MERGE_RANGE * MERGE_RANGE
                    }
                ) {
                    neutralGenerators += Generator(resource, at, null)
                }
            }
        }
        generators = islandGenerators.values + neutralGenerators
    }

    private fun items(box: AABB, wanted: (Currency) -> Boolean): List<ItemEntity> =
        level.getEntities(null as Entity?, box) {
            it is ItemEntity && it.isAlive && Currency.of(it.item.item)?.let(wanted) == true
        }.filterIsInstance<ItemEntity>()

    private fun npcNear(spawn: Vec3, test: (Entity) -> Boolean): Vec3? = level
        .getEntities(null as Entity?, AABB.ofSize(spawn, NPC_RANGE * 2, NPC_RANGE * 2, NPC_RANGE * 2)) { test(it) }
        .filter { it.position().distanceToSqr(spawn) <= NPC_RANGE * NPC_RANGE }
        .minByOrNull { it.position().distanceToSqr(spawn) }
        ?.position()

    /**
     * @agent claude-opus-5-5
     */
    private class SeenTeam(
        override val name: String,
        override val spawn: Vec3,
        override val bed: BlockPos?,
        override val isBedAlive: Boolean,
        val memberNames: Set<String>,
        override val members: List<Player>,
        override val shopkeeper: Vec3?,
        override val upgrader: Vec3?,
    ) : BedWarsTeam {

        override val chest: BlockPos? = null
    }

    private companion object {
        const val NPC_RANGE = 24.0
        const val MERGE_RANGE = 3.0
    }
}

/**
 * A team as the text shows it. [color] is the color of its bed; lime and green, cyan and light blue count as one.
 *
 * @property memberNames the names of the players on the team, as the level's players carry them
 * @property isBedAlive whether the text says the bed still stands
 * @agent claude-sonnet-5-5
 */
@ExperimentalAgentApi
public data class TeamFacts(
    public val name: String,
    public val color: DyeColor,
    public val memberNames: Set<String>,
    public val isBedAlive: Boolean,
)
