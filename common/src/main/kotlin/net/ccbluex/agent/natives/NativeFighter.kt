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
package net.ccbluex.agent.natives

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.fight.BoxArea
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.skills.fight.SphereArea
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG

/**
 * What a tick of a [NativeFighter] asks for, in the library's order.
 *
 * @agent claude-opus-5-6
 */
internal enum class NativeStep { STAND, PRESS, CHASE }

/**
 * A fight the library plays tick by tick from what [senses] show; what it does besides moving goes through [actions].
 *
 * @agent claude-opus-5-6
 */
internal class NativeFighter(
    val senses: NativeSenses,
    private val actions: NativeActions,
    skillLevel: SkillLevel,
    personality: Personality,
    rules: Rules,
    seed: Long,
) {
    private val arena = Arena.ofAuto()
    private val stance = arena.allocate(STANCE, Long.SIZE_BYTES.toLong())
    private val bout = arena.allocate(BOUT, Long.SIZE_BYTES.toLong())
    val body = NativeBody()
    private val segment: MemorySegment = Arena.ofConfined().use { local ->
        val level = local.allocateFrom(JAVA_DOUBLE, *skillLevel.numbers())
        val allowed = local.allocate(RULES, Long.SIZE_BYTES.toLong()).also { write(rules, personality, it) }
        create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(senses.segment, ActionTable.table, level, allowed, seed, out)
        }
    }

    /**
     * Multiplies the weight of the library's own score [name] of the list [kind].
     */
    fun weighScore(kind: Int, name: String, factor: Double): Unit = text(name) { text, length ->
        NativeLibrary.check(WEIGH_SCORE.invoke(segment, kind, text, length, factor) as Int)
    }

    /**
     * Counts what [NativeActions.score] gives for [index] in the list [kind].
     */
    fun addScore(kind: Int, name: String, index: Int): Unit = text(name) { text, length ->
        NativeLibrary.check(ADD_SCORE.invoke(segment, kind, text, length, index) as Int)
    }

    private fun text(name: String, use: (text: MemorySegment, length: Int) -> Unit) {
        val bytes = name.encodeToByteArray()
        Arena.ofConfined().use { use(it.allocateFrom(JAVA_BYTE, *bytes), bytes.size) }
    }

    /**
     * The player for the next tick: who it is, how far and how hard it hits now, and whom it was told to fight.
     */
    fun stand(
        id: Int,
        reach: ClosedFloatingPointRange<Double>,
        strength: Float,
        engaged: Int?,
        attacker: Int?,
        isHurt: Boolean,
        isUsingItem: Boolean,
        isEating: Boolean,
    ) {
        stance.set(JAVA_DOUBLE, 0, reach.start)
        stance.set(JAVA_DOUBLE, 8, reach.endInclusive)
        stance.set(JAVA_FLOAT, 16, strength)
        stance.set(JAVA_INT, 20, id)
        stance.set(JAVA_INT, 24, engaged ?: 0)
        stance.set(JAVA_INT, 28, attacker ?: 0)
        stance.setFlags(32, engaged != null, attacker != null, isHurt, isUsingItem, isEating)
    }

    fun tick(terrain: MemorySegment): NativeStep {
        val status = ActionTable.during(actions) {
            NativeLibrary.check(
                TICK.invoke(
                    segment, senses.segment, terrain, body.traits, body.player.segment, body.view, stance,
                    body.pressed, bout,
                ) as Int,
            )
        }
        return NativeStep.entries[status]
    }

    /**
     * Ends what it was doing.
     */
    fun rest() {
        ActionTable.during(actions) { NativeLibrary.check(REST.invoke(segment) as Int) }
        bout.fill(0)
    }

    val chase: Vec3 get() = bout.vector(0)
    val target: Int? get() = bout.get(JAVA_INT, 24).takeIf { bout.get(JAVA_BYTE, 28).toInt() != 0 }
    val isBusy: Boolean get() = bout.get(JAVA_BYTE, 29).toInt() != 0
    val isHealing: Boolean get() = bout.get(JAVA_BYTE, 30).toInt() != 0

    private companion object {
        const val STANCE = 40L
        const val BOUT = 32L
        const val RULES = 152L
        val NEW = NativeLibrary.function("ma_fight_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS)
        val FREE = NativeLibrary.function("ma_fight_free", ADDRESS)
        val WEIGH_SCORE =
            NativeLibrary.function("ma_fight_weigh_score", ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE)
        val ADD_SCORE = NativeLibrary.function("ma_fight_add_score", ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT)
        val REST = NativeLibrary.function("ma_fight_rest", ADDRESS)
        val TICK = NativeLibrary.function(
            "ma_fight_tick", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
        )
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun SkillLevel.numbers(): DoubleArray =
    doubleArrayOf(cps, aim, reaction, noise, strength, technique, reach, spread, miss, strafe) +
        listOf(melee, blast).flatMap { listOf(it.skill, it.cooldown, it.slowness, it.placement) }

/**
 * @agent claude-opus-5-6
 */
private fun write(rules: Rules, personality: Personality, to: MemorySegment) {
    val numbers = doubleArrayOf(
        rules.blastWeight, rules.range, rules.cps, rules.reaction, rules.critChance, rules.wtapChance,
        personality.patience,
    )
    numbers.forEachIndexed { index, number -> to.setAtIndex(JAVA_DOUBLE, index.toLong(), number) }
    rules.ringCentre?.let { to.setVector(56, it) }
    val area = when (val area = rules.area) {
        is BoxArea -> {
            to.setVector(80, Vec3(area.min.x.toDouble(), area.min.y.toDouble(), area.min.z.toDouble()))
            to.setVector(104, Vec3(area.max.x + 1.0, area.max.y + 1.0, area.max.z + 1.0))
            1
        }
        is SphereArea -> {
            to.setVector(80, area.centre)
            to.set(JAVA_DOUBLE, 104, area.radius)
            2
        }
        else -> 0
    }
    to.set(JAVA_INT, 128, rules.skills.fold(0) { skills, skill -> skills or (1 shl skill.ordinal) })
    to.set(JAVA_BYTE, 132, personality.fighting.ordinal.toByte())
    to.set(JAVA_BYTE, 133, rules.strafe.ordinal.toByte())
    to.set(JAVA_BYTE, 134, area.toByte())
    to.setFlags(
        135, rules.ringCentre != null, rules.oldCombat, rules.instantSoup, rules.crits, rules.attacks,
        rules.hitReactions, rules.alwaysGuard, rules.guardsEdges, rules.retaliates, rules.hunts,
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun MemorySegment.setFlags(at: Long, vararg flags: Boolean) {
    flags.forEachIndexed { index, flag -> set(JAVA_BYTE, at + index, if (flag) 1 else 0) }
}
