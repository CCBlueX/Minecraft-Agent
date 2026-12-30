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

package net.ccbluex.agent.skills.fight

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.walk.isHeadClear
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.abs

/**
 * Outnumbered single-file kiting: escapes multi-opponent pincers and orbits inside safe inland ground while attacks
 * recharge or targets are invulnerable, holding facing inside close armed combat so chasing opponents walk into reach.
 *
 * @agent gemini-4-neon
 */
internal class Kiting(private val fight: BuiltInFight) {

    private data class State(
        val here: Vec3,
        val focus: LivingEntity,
        val closeThreats: List<LivingEntity>,
        val focusDist: Double,
        val closing: Double,
        val nearestOther: Double,
        val hereEdge: Double,
    )

    private data class Flags(
        val hereSpace: Double,
        val pincered: Boolean,
        val riskyEdge: Boolean,
        val commitTurn: Boolean,
        val armed: Boolean,
    )

    private var lastDir: Vec3? = null
    private var prevFocusId = -1
    private var prevFocusDist = Double.MAX_VALUE
    private val floorCache = Long2ByteOpenHashMap()
    private var floorBaseY = 0

    fun stop() {
        lastDir = null
        prevFocusId = -1
        prevFocusDist = Double.MAX_VALUE
        floorCache.clear()
    }

    private fun cellKind(point: Vec3): Byte {
        val x = Mth.floor(point.x)
        val z = Mth.floor(point.z)
        val key = BlockPos.asLong(x, 0, z)
        val cached = floorCache.get(key)
        if (cached != 0.toByte()) return cached
        val probe = Vec3(x + 0.5, floorBaseY.toDouble(), z + 0.5)
        val feet = BlockPos(x, floorBaseY, z)
        val level = fight.body.level
        val kind = when {
            !EdgeGuard.hasFloor(level, probe, EdgeGuard.VOID_DEPTH) -> CELL_VOID
            EdgeGuard.isSolid(level, feet) && EdgeGuard.isSolid(level, feet.above()) -> CELL_WALL
            else -> CELL_OPEN
        }
        floorCache.put(key, kind)
        return kind
    }

    private fun hasGround(point: Vec3): Boolean = cellKind(point) != CELL_VOID

    private fun isPassable(point: Vec3): Boolean {
        val kind = cellKind(point)
        return if (fight.rules.guardsEdges) kind == CELL_OPEN else kind != CELL_WALL
    }

    /**
     * Drives outnumbered kiting when two or more active opponents threaten the fighter; returns true when kiting
     * took over steering this tick.
     */
    fun tick(focus: LivingEntity, threats: List<LivingEntity>): Boolean {
        val here = fight.player.position()
        val closeThreats = activeCloseThreats(here, threats)
        if (closeThreats.isEmpty()) {
            stop()
            return false
        }
        floorCache.clear()
        floorBaseY = Mth.floor(here.y)
        return drive(here, focus, closeThreats)
    }

    private fun activeCloseThreats(here: Vec3, threats: List<LivingEntity>): List<LivingEntity> =
        if (fight.skillLevel.technique < 0.5 || fight.runner.active != null || !fight.rules.attacks) {
            emptyList()
        } else {
            threats.filter { Aiming.horizontal(here, it.position()) <= 10.0 }
        }

    private fun drive(here: Vec3, focus: LivingEntity, closeThreats: List<LivingEntity>): Boolean {
        val focusDist = fight.reachDistance(focus)
        val closing = if (prevFocusId == focus.id && prevFocusDist.isFinite()) prevFocusDist - focusDist else 0.0
        prevFocusId = focus.id
        prevFocusDist = focusDist
        val nearestOther = closeThreats.minOf { Aiming.horizontal(here, it.position()) }
        val hereEdge = if (fight.rules.guardsEdges) {
            EdgeGuard.nearestVoidDistance(here, Spacing.SAFE_CORE_SCAN, ::hasGround) { cellKind(it) == CELL_WALL }
        } else {
            Spacing.SAFE_CORE_SCAN
        }
        val state = State(
            here = here, focus = focus, closeThreats = closeThreats, focusDist = focusDist,
            closing = closing, nearestOther = nearestOther, hereEdge = hereEdge,
        )
        if (shouldFinishEdge(state)) return false
        if (airInlandBrake(here)) return true
        val armed = fight.cpsMode || fight.hands.mainHand.isSword || fight.hands.mainHand.isAxe
        val pincered = isPincered(here, focus, closeThreats)
        val riskyEdge = isRiskyEdge(here, focus, hereEdge)
        val flags = Flags(
            hereSpace = EdgeGuard.nearestVoidDistance(here, Spacing.SAFE_CORE_SCAN, ::isPassable),
            pincered = pincered,
            riskyEdge = riskyEdge,
            commitTurn = shouldTurnIn(state, pincered, riskyEdge, armed),
            armed = armed,
        )
        return steer(state, flags)
    }

    private fun steer(state: State, flags: Flags): Boolean {
        val aim = Aiming.rotation(fight.player.eyePosition, state.focus.eyePosition)
        val yawToFocus = abs(Mth.wrapDegrees(aim.yRot - fight.yRot))
        if (!flags.armed && flags.commitTurn && !flags.riskyEdge &&
            canLungeNow(state.focus, state.focusDist, yawToFocus)
        ) {
            return false
        }
        val query = Spacing.Query(
            here = state.here, focus = state.focus, closeThreats = state.closeThreats, hereEdge = state.hereEdge,
            hereSpace = flags.hereSpace, guardsEdges = fight.rules.guardsEdges, lastDir = lastDir,
        )
        val mode = Spacing.Mode(
            armed = flags.armed,
            recharging = !isAlmostReady() || !isVulnerable(state.focus),
            isPassable = ::isPassable,
        )
        val dir = Spacing.bestDirection(query, mode) ?: return false
        lastDir = dir
        applySteering(state, flags, aim, dir)
        return true
    }

    private fun applySteering(state: State, flags: Flags, aim: ViewRotation, dir: Vec3) {
        val minOpp = minOf(state.focusDist, state.nearestOther)
        val faceFocus = shouldFaceFocus(state, flags, minOpp)
        fight.moveControlled = true
        if (faceFocus) {
            fight.lookAt(aim, BuiltInFight.FLICK)
            if (flags.armed) {
                steerArmedFacing(state, flags, dir, aim.yRot)
            } else {
                steerUnarmedFacing(state, flags, dir, aim.yRot)
            }
        } else {
            val sprintJump = minOpp >= minSprintJumpOpp(state, flags.armed) &&
                canSprintJump(state.here, dir, state.hereEdge)
            steerFlee(dir, sprintJump)
        }
        if (fight.player.onGround() && fight.forward > 0f && EdgeGuard.hasStepUp(fight.body.level, state.here, dir)) {
            fight.jump = true
        }
    }

    private fun shouldFaceFocus(state: State, flags: Flags, minOpp: Double): Boolean {
        val peelNow = state.focusDist <= fight.swingReach() + 0.35 && isVulnerable(state.focus) && isAlmostReady()
        val mustSprintEscape = state.hereEdge < Spacing.URGENT_EDGE_MARGIN && minOpp > fight.swingReach() + 0.5 ||
            flags.pincered && minOpp > fight.swingReach() + 0.4 && !isAlmostReady()
        val unarmedCounter = !flags.armed && minOpp <= 3.6 && isAlmostReady() && state.hereEdge >= 4.8
        return peelNow || !mustSprintEscape && (flags.commitTurn || flags.armed && minOpp <= 4.9 || unarmedCounter)
    }

    private fun minSprintJumpOpp(state: State, armed: Boolean): Double = when {
        armed && state.closeThreats.size >= 2 -> 5.5
        armed && state.hereEdge >= Spacing.SAFE_CORE_SCAN -> 5.0
        armed -> 5.2
        state.hereEdge >= Spacing.SAFE_CORE_SCAN -> 3.2
        state.closeThreats.size >= 2 -> 3.8
        else -> 3.3
    }

    private fun steerFlee(dir: Vec3, sprintJump: Boolean) {
        val targetYaw = dir.yRot
        fight.lookAt(ViewRotation(targetYaw, 0f), BuiltInFight.FLICK)
        if (abs(Mth.wrapDegrees(targetYaw - fight.yRot)) <= SPRINT_ALIGN_YAW) {
            fight.forward = 1f
            fight.strafe = 0f
            fight.sprint = true
            if (sprintJump) fight.jump = true
        } else {
            fight.footwork.stepTowardsDirection(dir, weave = false)
        }
    }

    private fun airInlandBrake(here: Vec3): Boolean {
        if (fight.player.onGround() || fight.player.hurtTime <= 0 || !fight.rules.guardsEdges) return false
        val inland = EdgeGuard.inlandDirection(here, hasGround = ::hasGround) ?: return false
        fight.moveControlled = true
        steerFlee(inland, sprintJump = false)
        return true
    }

    private fun canSprintJump(here: Vec3, dir: Vec3, hereEdge: Double): Boolean {
        if (!fight.player.onGround() || fight.player.hurtTime > 0) return false
        if (EdgeGuard.voidEdgeDistance(here, dir, 4.5, ::isPassable) < 4.5) return false
        val edgeClear = !fight.rules.guardsEdges ||
            hereEdge >= 5.5 && EdgeGuard.voidEdgeDistance(here, dir, 8.5, ::hasGround) >= 8.5
        return edgeClear && fight.player.isHeadClear(1.0)
    }

    private fun isVulnerable(focus: LivingEntity): Boolean {
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        return fight.cpsMode || focus.hurtTime <= lead + 3
    }

    private fun isAlmostReady(): Boolean = if (fight.cpsMode) {
        fight.tick >= fight.striking.nextAttack - 2
    } else {
        fight.body.attackStrength >= fight.striking.threshold - 0.32
    }

    private fun canLungeNow(focus: LivingEntity, focusDist: Double, yawToFocus: Float): Boolean {
        if (yawToFocus > 40f || focusDist > fight.swingReach() + 1.6) return false
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        val ready = fight.body.attackStrength >= fight.striking.threshold - 0.10
        return ready && focus.hurtTime <= lead + 1
    }

    private fun isRiskyEdge(here: Vec3, focus: LivingEntity, hereEdge: Double): Boolean =
        fight.rules.guardsEdges && hereEdge < 5.8 && EdgeGuard.canKnockOff(
            attacker = focus.position(),
            here = here,
            hasGround = { EdgeGuard.hasFloor(fight.body.level, it, EdgeGuard.VOID_DEPTH) },
            isWall = { EdgeGuard.isWallAt(fight.body.level, it) },
            carry = 6.8,
        )

    private fun shouldFinishEdge(state: State): Boolean = fight.rules.guardsEdges &&
        state.hereEdge >= 4.8 && state.nearestOther > 3.4 && state.focusDist <= 5.5 &&
        EdgeGuard.canKnockOffTarget(fight.body.level, state.here, state.focus.position())

    private fun shouldTurnIn(state: State, pincered: Boolean, riskyEdge: Boolean, armed: Boolean): Boolean {
        val turnRange = if (armed) 6.6 else 5.6
        if (!isVulnerable(state.focus) || !isAlmostReady() || state.focusDist > turnRange) return false
        val knockOff = canKnockOffFocus(state)
        val finishCap = if (fight.hands.mainHand.isSword || fight.hands.mainHand.isAxe) 12.0 else 10.0
        val finish = Striking.life(state.focus) <= finishCap && state.focusDist <= fight.swingReach() + 1.1
        if (riskyEdge) return knockOff || finish && state.nearestOther > 3.4
        return knockOff || finish || isSeparatedOrPeel(state, pincered)
    }

    private fun canKnockOffFocus(state: State): Boolean = fight.rules.guardsEdges &&
        state.hereEdge >= SAFE_KNOCKOFF_EDGE &&
        EdgeGuard.canKnockOffTarget(fight.body.level, state.here, state.focus.position()) &&
        state.nearestOther > KNOCKOFF_OTHER_RANGE

    private fun isSeparatedOrPeel(state: State, pincered: Boolean): Boolean {
        val separated = !pincered && (
            state.nearestOther > state.focusDist + 0.7 ||
                state.nearestOther > 4.4 ||
                state.focusDist <= fight.swingReach() + 0.6
            )
        val emergencyPeel = state.focusDist <= fight.swingReach() ||
            state.focusDist <= fight.swingReach() + 0.2 && state.nearestOther > 3.5
        return separated || emergencyPeel
    }

    private fun isPincered(here: Vec3, focus: LivingEntity, threats: List<LivingEntity>): Boolean {
        val toFocus = Spacing.horizontalUnit(here, focus.position()) ?: return false
        return threats.any { other ->
            val dist = Aiming.horizontal(here, other.position())
            val toOther = Spacing.horizontalUnit(here, other.position())
            dist <= 6.5 && toOther != null && toFocus.dot(toOther) < Spacing.PINCER_DOT
        }
    }

    private fun steerArmedFacing(state: State, flags: Flags, dir: Vec3, aimYaw: Float) {
        if (!isAlmostReady() || !isVulnerable(state.focus)) {
            fight.footwork.stepTowardsDirection(dir, weave = false)
            return
        }
        val aligned = abs(Mth.wrapDegrees(aimYaw - fight.yRot)) <= SPRINT_ALIGN_YAW
        val toFocus = Spacing.horizontalUnit(state.here, state.focus.position())
        val safeAhead = toFocus != null && (
            !fight.rules.guardsEdges || EdgeGuard.voidEdgeDistance(state.here, toFocus, 4.0, ::hasGround) >= 3.5
            )
        val knockOff = fight.rules.guardsEdges && state.hereEdge >= SAFE_KNOCKOFF_EDGE &&
            EdgeGuard.canKnockOffTarget(fight.body.level, state.here, state.focus.position())
        val modernStrike = !fight.cpsMode &&
            fight.body.attackStrength >= fight.striking.threshold - 0.12 &&
            state.focus.hurtTime <= 1 &&
            state.focusDist <= fight.swingReach() + 1.05 &&
            (state.nearestOther >= state.focusDist + 0.6 || state.nearestOther >= 4.4)
        val cpsIntercept = fight.cpsMode &&
            state.focusDist in (fight.swingReach() + 0.15)..(fight.swingReach() + 1.05) &&
            state.nearestOther >= state.focusDist + 0.6
        val intercept = aligned && safeAhead && !flags.riskyEdge && (modernStrike || cpsIntercept)
        when {
            aligned && safeAhead && knockOff && state.focusDist <= fight.swingReach() + 1.6 &&
                state.nearestOther > KNOCKOFF_OTHER_RANGE -> {
                fight.forward = 1f; fight.strafe = 0f; fight.sprint = true
            }
            intercept -> {
                fight.forward = 1f; fight.strafe = 0f; fight.sprint = true
            }
            state.focusDist <= fight.swingReach() + 0.85 -> {
                fight.footwork.stepTowardsDirection(dir, weave = false)
            }
            aligned && safeAhead && !flags.riskyEdge && flags.commitTurn && state.closing <= 0.08 -> {
                fight.forward = 1f; fight.strafe = 0f
                fight.sprint = state.focusDist > fight.swingReach() + 1.1
            }
            else -> fight.footwork.stepTowardsDirection(dir, weave = false)
        }
    }

    private fun steerUnarmedFacing(state: State, flags: Flags, dir: Vec3, aimYaw: Float) {
        val toFocus = Spacing.horizontalUnit(state.here, state.focus.position())
        val safeAhead = toFocus != null && (
            !fight.rules.guardsEdges || EdgeGuard.voidEdgeDistance(state.here, toFocus, 4.0, ::hasGround) >= 3.5
            )
        val ready = fight.body.attackStrength >= Striking.SPRINT_HIT
        val aligned = abs(Mth.wrapDegrees(aimYaw - fight.yRot)) <= SPRINT_ALIGN_YAW
        if (ready && safeAhead && !flags.riskyEdge && aligned && state.focusDist <= fight.swingReach() + 0.55) {
            fight.forward = 1f; fight.strafe = 0f; fight.sprint = true
        } else {
            fight.footwork.stepTowardsDirection(dir, weave = false)
        }
    }

    private companion object {
        const val CELL_OPEN: Byte = 1
        const val CELL_WALL: Byte = 2
        const val CELL_VOID: Byte = -1
        const val SAFE_KNOCKOFF_EDGE = 4.5
        const val KNOCKOFF_OTHER_RANGE = 3.2
        const val SPRINT_ALIGN_YAW = 35f
    }
}
