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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.diggingSlot
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.isLava
import net.ccbluex.agent.world.isPassable
import net.ccbluex.agent.world.isRoom
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * @agent gemini-4-neon
 */
internal enum class PortalHazard {
    LAVA_TRAP,
    COBWEB_TRAP,
    OBSIDIAN_CAGE,
    CRYSTAL_AMBUSH,
    PLAYER_AMBUSH,
}

/**
 * What waits at a [portal]. The [exit] is the softest block of a cage, the [camper] the closest opponent.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class PortalTrap(
    val portal: BlockPos,
    val hazards: List<PortalHazard>,
    val exit: BlockPos?,
    val camper: Player?,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal sealed interface PortalEscape {
    data object ProtectFromFire : PortalEscape

    data class Clear(val trap: Trap) : PortalEscape

    data object AvoidAmbush : PortalEscape

    data object Teleport : PortalEscape
}

/**
 * Gets the bot away from portals that others have trapped.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class PortalTraps(
    private val session: Session,
    private val traps: Traps,
    private val hazards: Hazards,
    private val flight: Flight,
) {
    private val agent = session.agent
    private val senses = session.senses
    private val player get() = agent.body.player
    private val level get() = agent.body.level

    fun find(): PortalTrap? {
        val feet = player.blockPosition()
        val portal = level.nearestPortal(feet, radius = 4) ?: return null
        val around = listOf(feet, portal).flatMap { cells(it.offset(-2, -1, -2), it.offset(2, 2, 2)) }
        val exit = if (isCaged(feet, portal)) level.softestWall(feet) else null
        val camper = session.opponents.filter { portal.closerToCenterThan(it.position(), 10.0) }
            .minByOrNull { it.distanceTo(player) }
        val found = listOfNotNull(
            PortalHazard.LAVA_TRAP.takeIf { around.any(level::isLava) },
            PortalHazard.COBWEB_TRAP.takeIf { around.any(level::isWeb) },
            PortalHazard.OBSIDIAN_CAGE.takeIf { exit != null },
            PortalHazard.CRYSTAL_AMBUSH.takeIf { hasExplosivesNear(portal) },
            PortalHazard.PLAYER_AMBUSH.takeIf { camper != null },
        )
        return if (found.isEmpty()) null else PortalTrap(portal, found, exit, camper)
    }

    /**
     * Whether walls keep a walk from [feet] within 3 blocks of the [portal], a hard one among them.
     */
    private fun isCaged(feet: BlockPos, portal: BlockPos): Boolean {
        val seen = hashSetOf(feet)
        val queue = ArrayDeque(listOf(feet))
        var hasHardWall = false
        while (queue.isNotEmpty() && seen.size < 18) {
            val cell = queue.removeFirst()
            if (maxOf(abs(cell.x - portal.x), abs(cell.z - portal.z)) >= 3) return false
            for (direction in Direction.Plane.HORIZONTAL) {
                val side = cell.relative(direction)
                val step = stepOnto(cell, side)
                when {
                    step == null ->
                        hasHardWall = hasHardWall || level.isHardWall(side) || level.isHardWall(side.above())
                    seen.add(step) -> queue.addLast(step)
                }
            }
        }
        return hasHardWall
    }

    private fun stepOnto(from: BlockPos, side: BlockPos): BlockPos? = when {
        level.isRoom(side) -> side
        level.isPassable(from.above(2)) && level.isRoom(side.above()) -> side.above()
        else -> null
    }

    private fun hasExplosivesNear(portal: BlockPos): Boolean {
        val area = AABB(portal).inflate(7.0)
        if (level.getEntitiesOfClass(EndCrystal::class.java, area) { it.isAlive }.isNotEmpty()) return true
        return level.dimension() != Level.NETHER &&
            level.nearestBlock(portal, 5, heights = -2..3) { _, state -> state.isChargedAnchor } != null
    }

    fun plan(trap: PortalTrap): PortalEscape {
        val feet = player.blockPosition()
        val hasLava = PortalHazard.LAVA_TRAP in trap.hazards
        val canPour = level.dimension() != Level.NETHER && player.usableSlot(Items.WATER_BUCKET) >= 0
        return when {
            hasLava && !player.hasEffect(MobEffects.FIRE_RESISTANCE) && Buff.againstFire(player) != null ->
                PortalEscape.ProtectFromFire
            PortalHazard.CRYSTAL_AMBUSH in trap.hazards -> PortalEscape.AvoidAmbush
            hasLava && canPour -> PortalEscape.Clear(Trap(TrapKind.LAVA, feet))
            PortalHazard.COBWEB_TRAP in trap.hazards -> {
                val web = cells(feet.offset(-1, 0, -1), feet.offset(1, 2, 1)).firstOrNull(level::isWeb)
                PortalEscape.Clear(Trap(TrapKind.COBWEB, web ?: feet))
            }
            trap.exit != null -> leaveCage(trap.exit, trap.camper)
            trap.camper != null && canTeleport() -> PortalEscape.Teleport
            else -> PortalEscape.AvoidAmbush
        }
    }

    private fun leaveCage(exit: BlockPos, camper: Player?): PortalEscape {
        val hasChorus = player.usableSlot(Items.CHORUS_FRUIT) >= 0
        val shouldTeleport = !hasChorus && canTeleport() && !canBreakQuickly(exit, camper)
        return if (shouldTeleport) PortalEscape.Teleport else PortalEscape.Clear(Trap(TrapKind.BOXED_IN, exit))
    }

    private fun canTeleport(): Boolean = !senses.isCombatTagged &&
        (senses.commands.teleport.home != null || session.randomTeleport(level.dimension()) != null)

    private fun canBreakQuickly(exit: BlockPos, camper: Player?): Boolean {
        val state = level.getBlockState(exit)
        val hardness = state.getDestroySpeed(level, exit)
        if (!senses.canModify(exit) || hardness < 0f) return false
        val tool = agent.diggingSlot(state)
        return hardness < 10f ||
            camper == null && tool >= 0 && player.inventory.getItem(tool).isCorrectToolForDrops(state)
    }

    /**
     * One tick of [escape], except the teleport, which takes a job.
     */
    fun escape(trap: PortalTrap, escape: PortalEscape) {
        agent.skills.fight?.disengage()
        session.equipTotem()
        when (escape) {
            PortalEscape.ProtectFromFire -> Buff.againstFire(player)?.let(agent::take)
            is PortalEscape.Clear -> traps.escape(escape.trap)
            PortalEscape.AvoidAmbush -> avoidAmbush(trap)
            PortalEscape.Teleport -> Unit
        }
    }

    private fun avoidAmbush(trap: PortalTrap) {
        val feet = player.blockPosition()
        val hazard = if (PortalHazard.CRYSTAL_AMBUSH in trap.hazards) hazards.find(trap.camper) else null
        when {
            hazard != null -> hazards.evade(hazard)
            trap.camper != null -> flight.flee(trap.camper)
            PortalHazard.LAVA_TRAP !in trap.hazards -> Unit
            level.isLava(feet) -> traps.escape(Trap(TrapKind.LAVA, feet))
            else -> {
                flight.stepAwayFrom(Vec3.atBottomCenterOf(trap.portal), distance = 6.0)
                agent.body.press(runForward(), exact = false)
            }
        }
    }
}
