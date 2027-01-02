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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.glide.Controls
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.pathfinder.glide.Rockets
import net.ccbluex.agent.pathfinder.glide.Steering
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * A [Passage] that the native library steers through the blocks of the [NativeSnapshot] it was last shown.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativePassage(
    override val target: Vec3,
    private val rockets: Rockets,
    clearance: Double,
    landsAtTarget: Boolean,
) : Steering {

    private val arena = Arena.ofAuto()
    private val passage = Arena.ofConfined().use { local ->
        create(arena, FREE) { out ->
            NEW.invoke(local.allocate(VECTOR, NativePlayer.ALIGNMENT).also { it.setVector(0, target) }, clearance,
                byte(landsAtTarget), out)
        }
    }
    private val steering = arena.allocate(SIZE, NativePlayer.ALIGNMENT)
        .also { it.set(JAVA_DOUBLE, 72, Double.POSITIVE_INFINITY) }

    /**
     * Whether touching down unhurt next to the target ends the glide.
     */
    public var landsAtTarget: Boolean = landsAtTarget
        set(value) {
            if (value != field) NativeLibrary.check(LAND.invoke(passage, byte(value)) as Int)
            field = value
        }
    private var terrain: MemorySegment? = null

    /**
     * Blocks between the body and its route.
     */
    public val drift: Double get() = steering.get(JAVA_DOUBLE, 64)

    /**
     * Blocks left of the route.
     */
    public val remaining: Double get() = steering.get(JAVA_DOUBLE, 72)

    /**
     * Copies [blocks] for the ticks of a player of [traits] from here on.
     *
     * @agent claude-opus-5-6
     */
    public fun show(blocks: NativeSnapshot, traits: MotionTraits = MotionTraits.DEFAULT) {
        terrain?.let { blocks.updateTerrain(it) } ?: run { terrain = blocks.toTerrain(Arena.ofAuto(), traits) }
    }

    public fun follow(route: Route, reachesTarget: Boolean = route.canReach) {
        val corners = route.points.toList()
        Arena.ofConfined().use { local ->
            val points = local.allocate(JAVA_DOUBLE, corners.size * 3L)
            corners.forEachIndexed { index, point -> points.setVector(index * VECTOR, point) }
            NativeLibrary.check(FOLLOW.invoke(passage, points, corners.size, byte(reachesTarget)) as Int)
        }
    }

    override fun steer(position: Vec3, deltaMovement: Vec3, traits: MotionTraits): Controls {
        val terrain = checkNotNull(terrain) { "A passage needs blocks to steer through" }
        steering.setVector(0, position)
        steering.setVector(24, deltaMovement)
        steering.set(JAVA_DOUBLE, 48, traits.gravity)
        steering.set(JAVA_DOUBLE, 56, traits.effectiveGravity(0.0))
        steering.set(JAVA_INT, 80, rockets.left)
        steering.set(JAVA_INT, 84, rockets.burnTicks)
        steering.set(JAVA_INT, 88, rockets.boostTicks)
        NativeLibrary.check(STEER.invoke(passage, terrain, steering) as Int)
        val shouldFireRocket = steering.get(JAVA_BYTE, 100).toInt() != 0
        if (shouldFireRocket) rockets.fire()
        return Controls(
            steering.get(JAVA_FLOAT, 92), steering.get(JAVA_FLOAT, 96), shouldFireRocket, isBoosted = rockets.tick(),
        )
    }

    private companion object {
        const val SIZE = 104L

        val NEW = NativeLibrary.function("ma_passage_new", ADDRESS, JAVA_DOUBLE, JAVA_BYTE, ADDRESS)
        val FREE = NativeLibrary.function("ma_passage_free", ADDRESS)
        val FOLLOW = NativeLibrary.function("ma_passage_follow", ADDRESS, ADDRESS, JAVA_INT, JAVA_BYTE)
        val LAND = NativeLibrary.function("ma_passage_land", ADDRESS, JAVA_BYTE)
        val STEER = NativeLibrary.function("ma_passage_steer", ADDRESS, ADDRESS, ADDRESS)
    }
}

/**
 * The tick of an elytra in the native library.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public object NativeElytra {
    private val TICK = NativeLibrary.function("ma_elytra_tick", ADDRESS, JAVA_FLOAT, JAVA_FLOAT, JAVA_BYTE, JAVA_DOUBLE)

    public fun tick(
        deltaMovement: Vec3,
        yRot: Float,
        xRot: Float,
        isBoosted: Boolean,
        traits: MotionTraits = MotionTraits.DEFAULT,
    ): Vec3 =
        Arena.ofConfined().use { arena ->
            val delta = arena.allocate(VECTOR, NativePlayer.ALIGNMENT)
            delta.setVector(0, deltaMovement)
            val gravity = traits.effectiveGravity(deltaMovement.y)
            NativeLibrary.check(TICK.invoke(delta, yRot, xRot, byte(isBoosted), gravity) as Int)
            delta.vector(0)
        }
}
