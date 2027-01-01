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

package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.AbstractSkeleton
import net.ccbluex.agent.world.entity.Blaze
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.Enderman
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Ghast
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.Spider
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * A survival player's reflexes, ticked by the game mode before its plan: swim to air before drowning, climb out of
 * powder snow, take a creeper's blast on the shield or back away from it, back away from pillagers, which come in
 * patrols and shoot from afar, and fight the nearest hostile mob that comes close, or is at a teammate nearby
 * ([net.ccbluex.agent.skills.games.RoundSenses.isTeammate]), while armed and not outmatched, else back away, as also
 * from one it fought for half a minute in vain. While it is busy with one, the plan waits.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class Dangers {

    /**
     * The mob fought or fled from now; null when none.
     */
    public var threat: Mob? = null
        private set

    /**
     * How many hostile mobs had the player in sight when it last looked.
     *
     * @agent claude-opus-5-6
     */
    internal var inSight: Int = 0
        private set

    /**
     * Whether a skeleton hits the player from farther off than it fights.
     *
     * @agent claude-opus-5-6
     */
    internal var isShotAt: Boolean = false
        private set

    private var isInNether = false
    private var isGuarding = false
    private var calmTicks = 0
    private var engagedAt = 0L
    private var lastAir: Vec3? = null

    /**
     * Whether the player is busy with a danger this tick. [sheltered] players, dug in for the night, only fight what
     * reaches them.
     *
     * @agent gemini-4-neon
     */
    public fun tick(agent: Agent, sheltered: Boolean): Boolean {
        val player = agent.body.player
        isInNether = agent.body.level.dimension() == Level.NETHER
        if (!player.isUnderWater) lastAir = player.position()
        if (handleHazard(agent, player)) return true
        return handleMobs(agent, player, sheltered)
    }

    private fun handleHazard(agent: Agent, player: Player): Boolean {
        if (player.isUnderWater && player.airSupply < player.maxAirSupply * 2 / 3) {
            agent.skills.fight?.disengage()
            val air = airNear(player) ?: lastAir ?: player.position().add(0.0, SURFACE_RISE, 0.0)
            agent.walkTo(air, 0.5)
            return true
        }
        if (inPowderSnow(player)) {
            agent.skills.fight?.disengage()
            agent.takeMovement()
            firmGround(player)?.let { ground ->
                val move = getDirectionalInputTowards(ground.subtract(player.position()), agent.body.inputYRot)
                agent.press(move.copy(jump = true), exact = true)
            }
            return true
        }
        return false
    }

    private fun handleMobs(agent: Agent, player: Player, sheltered: Boolean): Boolean {
        val hostiles = player.level().getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(ENGAGE_RANGE)) {
            it is Enemy && it.isAlive && !isPeaceful(it, player)
        }
        inSight = hostiles.count(player::hasLineOfSight)
        isShotAt = player.hurtTime > 0 && !isInNether &&
            player.level().getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(ARCHER_RANGE)) {
                it is AbstractSkeleton && it !in hostiles && it.isAlive && player.hasLineOfSight(it)
            }.isNotEmpty()
        if (isGuarding) {
            isGuarding = false
            if (hostiles.none { it is Creeper && it.distanceTo(player) < CREEPER_RANGE }) agent.body.releaseUsingItem()
        }
        val creeper = hostiles.filterIsInstance<Creeper>()
            .filter { it.distanceTo(player) < CREEPER_RANGE && player.hasLineOfSight(it) }
            .minByOrNull { it.distanceTo(player) }
        if (creeper != null && (!sheltered || isReachedBy(player, creeper))) {
            if (guard(agent, creeper)) return true
            flee(agent, creeper.position())
            engage(agent, creeper, fight = false)
            return true
        }
        val raiders = if (sheltered) emptyList() else findRaiders(player)
        if (raiders.isNotEmpty()) {
            val centre = raiders.fold(Vec3.ZERO) { sum, mob -> sum.add(mob.position()) }.scale(1.0 / raiders.size)
            flee(agent, centre)
            engage(agent, raiders.minBy { it.distanceTo(player) }, fight = false)
            return true
        }
        return engageOrRetreat(agent, player, hostiles, sheltered)
    }

    /**
     * Whether [creeper] walks up to the shelter of [player] through a wall not closed yet.
     *
     * @agent claude-opus-5-6
     */
    private fun isReachedBy(player: Player, creeper: Creeper): Boolean {
        val feet = player.blockPosition()
        return abs(creeper.y - player.y) < 1.5 && Direction.Plane.HORIZONTAL.any { side ->
            player.level().getBlockState(feet.relative(side)).canBeReplaced()
        }
    }

    /**
     * Takes the blast of [creeper] on a raised shield; false without one or when the blast does not come.
     *
     * @agent claude-opus-5-6
     */
    private fun guard(agent: Agent, creeper: Creeper): Boolean {
        val body = agent.body
        val hasShield = body.player.offhandItem.`is`(Items.SHIELD) && !body.player.cooldowns.isOnCooldown(Items.SHIELD)
        if (!hasShield || threat === creeper && agent.ticks - engagedAt > GUARD_TICKS) return false
        engage(agent, creeper, fight = false)
        agent.takeMovement()
        body.look(ViewRotation.fromVector(creeper.eyePosition.subtract(body.player.eyePosition)), LookPurpose.AIM)
        if (!body.isUsingItem) body.startUsingItem(InteractionHand.OFF_HAND)
        isGuarding = true
        return true
    }

    private fun findRaiders(player: Player): List<Mob> {
        val level = player.level()
        return level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(PATROL_RANGE)) { mob ->
            val pos = mob.blockPosition()
            val surface = level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, pos.x, pos.z)
            mob.isAlive && mob.typeId in RAIDERS && abs(mob.y - player.y) <= RAIDER_DY &&
                (player.hasLineOfSight(mob) || pos.y >= surface - 2)
        }
    }

    private fun engageOrRetreat(
        agent: Agent,
        player: Player,
        hostiles: List<Mob>,
        sheltered: Boolean,
    ): Boolean {
        val reach = if (sheltered) SHELTERED_RANGE else ENGAGE_RANGE
        val near = hostiles.filter { it !is Creeper && it.distanceTo(player) < reach && player.hasLineOfSight(it) }
        val target = near.minByOrNull { it.distanceTo(player) } ?: if (sheltered) null else guarded(agent, player)
        if (target == null) return threat != null && calm(agent)
        if (isOutOfReach(agent, player, target)) {
            agent.skills.fight?.disengage()
            return false
        }
        val outmatched = isOutmatched(agent, player, near, target)
        if (outmatched && near.isEmpty()) return threat != null && calm(agent)
        if (outmatched && !sheltered && !isCornered(player, near, target)) {
            val centre = near.fold(Vec3.ZERO) { sum, mob -> sum.add(mob.position()) }.scale(1.0 / near.size)
            flee(agent, centre)
            engage(agent, target, fight = false)
        } else {
            engage(agent, target, fight = true)
        }
        return true
    }

    /**
     * Whether [target] stays away however long the player tries to get at it, such as across a gap.
     *
     * @agent claude-opus-5-6
     */
    private fun isOutOfReach(agent: Agent, player: Player, target: Mob): Boolean =
        threat === target && agent.ticks - engagedAt > REACH_TICKS && target.distanceTo(player) > CORNERED_RANGE

    private fun isOutmatched(agent: Agent, player: Player, near: List<Mob>, target: Mob): Boolean =
        !isArmed(player) && !isLoneArcher(near, target) || player.health <= RETREAT_HEALTH ||
            near.size > 2 && player.health < OUTNUMBERED_HEALTH ||
            threat === target && agent.ticks - engagedAt > FIGHT_TICKS

    /**
     * Whether [target] alone shoots at the player, which hits whoever runs away but loses even to bare hands.
     *
     * @agent claude-opus-5-6
     */
    private fun isLoneArcher(near: List<Mob>, target: Mob): Boolean = near.size == 1 && target is AbstractSkeleton

    /**
     * Underground there is no outrunning them: it fights the only one and any that is at it.
     *
     * @agent claude-opus-5-6
     */
    private fun isCornered(player: Player, near: List<Mob>, target: Mob): Boolean {
        val feet = player.blockPosition()
        return (near.size == 1 || target.distanceTo(player) < CORNERED_RANGE) &&
            feet.y < player.level().getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, feet.x, feet.z) - 2
    }

    private fun calm(agent: Agent): Boolean {
        if (++calmTicks < CALM_TICKS && threat?.isAlive == true) return true
        agent.skills.fight?.disengage()
        threat = null
        return false
    }

    private fun guarded(agent: Agent, player: Player): Mob? {
        val senses = agent.senses ?: return null
        return agent.body.players()
            .filter { it !== player && it.isAlive && it.distanceTo(player) < GUARD_RANGE && senses.isTeammate(it) }
            .flatMap { mate ->
                player.level().getEntitiesOfClass(Mob::class.java, mate.boundingBox.inflate(3.0)) {
                    it is Enemy && it !is Creeper && it.isAlive && !isPeaceful(it, mate) && player.hasLineOfSight(it)
                }
            }
            .minByOrNull { it.distanceTo(player) }
    }

    private fun inPowderSnow(player: Player): Boolean {
        val box = player.boundingBox.deflate(1.0E-3)
        return BlockPos.betweenClosed(
            BlockPos.containing(box.minX, box.minY, box.minZ),
            BlockPos.containing(box.maxX, box.maxY, box.maxZ),
        ).any { player.level().getBlockState(it).`is`(Blocks.POWDER_SNOW) }
    }

    private fun engage(agent: Agent, mob: Mob, fight: Boolean) {
        calmTicks = 0
        if (threat !== mob) {
            engagedAt = agent.ticks
        }
        threat = mob
        if (fight) agent.skills.fight?.engage(mob) else agent.skills.fight?.disengage()
    }

    private fun flee(agent: Agent, from: Vec3) {
        val player = agent.body.player
        agent.walkTo(wayOut(player.level(), player.blockPosition(), from), 0.5)
    }

    private fun isArmed(player: Player): Boolean = (0 until Inventory.INVENTORY_SIZE).any {
        val stack = player.inventory.getItem(it)
        stack.`is`(ItemTags.SWORDS) || stack.`is`(ItemTags.AXES)
    }

    private fun airNear(player: Player): Vec3? {
        val level = player.level()
        val eyes = BlockPos.containing(player.eyePosition)
        val seen = hashSetOf(eyes)
        val open = ArrayDeque(listOf(eyes))
        while (open.isNotEmpty()) {
            val pos = open.removeFirst()
            if (isAirPocket(level, pos)) {
                return Vec3.atBottomCenterOf(if (level.getFluidState(pos.below()).isEmpty) pos else pos.below())
            }
            for (direction in Direction.entries) {
                val next = pos.relative(direction)
                if (next.distChessboard(eyes) <= AIR_RANGE && seen.add(next) &&
                    level.getBlockState(next).getCollisionShape(level, next).isEmpty
                ) {
                    open += next
                }
            }
        }
        return null
    }

    private fun isAirPocket(level: Level, pos: BlockPos): Boolean =
        level.getBlockState(pos).isAir && level.getFluidState(pos).isEmpty && !level.getBlockState(pos.below()).isAir

    private fun firmGround(player: Player): Vec3? {
        val level = player.level()
        val feet = player.blockPosition()
        return BlockPos.betweenClosed(feet.offset(-SNOW_RANGE, -2, -SNOW_RANGE), feet.offset(SNOW_RANGE, 2, SNOW_RANGE))
            .map(BlockPos::immutable)
            .filter { pos -> isFirmGroundCell(level, pos) }
            .minByOrNull { it.distSqr(feet) }
            ?.let(Vec3::atBottomCenterOf)
    }

    private fun isFirmGroundCell(level: Level, pos: BlockPos): Boolean {
        val below = pos.below()
        return !level.getBlockState(pos).`is`(Blocks.POWDER_SNOW) &&
            !level.getBlockState(pos.above()).`is`(Blocks.POWDER_SNOW) &&
            level.getBlockState(pos).getCollisionShape(level, pos).isEmpty &&
            level.getBlockState(below).isFaceSturdy(level, below, Direction.UP) &&
            !level.getBlockState(below).`is`(Blocks.POWDER_SNOW)
    }

    /**
     * Whether [mob] is best left alone. In the Nether that is everything out of reach: there is always more of it
     * farther on, and piglins call others.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun isPeaceful(mob: Mob, player: Player): Boolean = when (mob) {
        is Enderman -> !mob.isCreepy
        is Blaze, is Ghast -> true
        is Spider -> player.level().isBrightOutside && mob.distanceTo(player) > SPIDER_RANGE
        else -> isInNether && mob.distanceTo(player) > NETHER_RANGE ||
            mob.typeId == ZOMBIFIED_PIGLIN && player.lastHurtByMob != mob
    }

    private companion object {
        const val ZOMBIFIED_PIGLIN = "minecraft:zombified_piglin"
        const val NETHER_RANGE = 5f
        const val SURFACE_RISE = 4.0
        const val ENGAGE_RANGE = 10.0
        const val GUARD_RANGE = 16f
        const val SHELTERED_RANGE = 4.0
        const val CREEPER_RANGE = 5.0
        const val GUARD_TICKS = 100
        const val PATROL_RANGE = 24.0
        const val RAIDER_DY = 8.0
        val RAIDERS = setOf("minecraft:pillager", "minecraft:vindicator", "minecraft:evoker", "minecraft:ravager")
        const val ARCHER_RANGE = 20.0
        const val SPIDER_RANGE = 3.0
        const val CALM_TICKS = 40
        const val RETREAT_HEALTH = 8f
        const val OUTNUMBERED_HEALTH = 16f
        const val FIGHT_TICKS = 600
        const val REACH_TICKS = 200
        const val CORNERED_RANGE = 3.5
        const val SNOW_RANGE = 5
        const val AIR_RANGE = 8
    }
}
