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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_HEIGHT
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_WIDTH
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.Player

/**
 * A player walking, sprinting, sneaking and jumping on land, tick for tick as LivingEntity.aiStep moves it.
 * Fluids, climbing and slow falling are left out. Collisions come from [terrain], so unlike [SimulatedPlayer] it
 * runs off the game thread.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L87-L392)
 *
 * @agent claude-opus-5-5
 */
@Suppress("TooManyFunctions")
public class PlayerMotion internal constructor(
    internal val terrain: BlockGrid,
    internal val traits: MotionTraits,
    internal val colliders: BlockColliders,
) {

    public constructor(terrain: BlockGrid, traits: MotionTraits = MotionTraits.DEFAULT) :
        this(terrain, traits, BlockColliders(terrain))

    public var x: Double = 0.0
        internal set
    public var y: Double = 0.0
        internal set
    public var z: Double = 0.0
        internal set
    public var deltaX: Double = 0.0
        internal set
    public var deltaY: Double = 0.0
        internal set
    public var deltaZ: Double = 0.0
        internal set
    public var onGround: Boolean = false
        internal set
    public var horizontalCollision: Boolean = false
        internal set
    public var isSprinting: Boolean = false
        internal set

    /**
     * Fall distance of the last landing as fall damage counts it, from the highest point since leaving the ground.
     */
    public var landingFall: Double = 0.0
        internal set

    internal var peakY = 0.0
    internal var jumpDelay = 0
    private val support = Support()
    internal val supportX: Int get() = support.x
    internal val supportY: Int get() = support.y
    internal val supportZ: Int get() = support.z
    internal val hasSupport: Boolean get() = support.exists

    /**
     * Entity.mainSupportingBlockPos: the block the feet stand on, null without one.
     */
    public val supportingBlock: BlockPos?
        get() = if (hasSupport) BlockPos(supportX, supportY, supportZ) else null

    /**
     * The block the feet are in, or over an edge the one above the block the player still stands on.
     */
    public val blockPosition: BlockPos
        get() {
            val feet = BlockPos.containing(x, y + FEET_PROBE, z)
            return if (hasSupport) BlockPos(supportX, feet.y, supportZ) else feet
        }

    /**
     * Entity.onGroundNoBlocks
     */
    private var groundWithoutBlocks = false

    internal var crouching = false
    internal var sneaking = false

    internal var airSprint = false
    internal var walked = 0f
    internal var nextStep = 0
    internal val edge = EdgeBackOff()

    public val position: Vec3
        get() = Vec3(x, y, z)

    public val deltaMovement: Vec3
        get() = Vec3(deltaX, deltaY, deltaZ)

    public val horizontalSpeed: Double
        get() = Mth.length(deltaX, deltaZ)

    /**
     * Resets position, velocity, ground state, and transient movement flags to a clean starting point.
     *
     * @agent gemini-4-neon
     */
    public fun reset(
        position: Vec3,
        motion: Vec3,
        onGround: Boolean,
        isSprinting: Boolean = false,
        jumpDelay: Int = 0,
    ) {
        x = position.x
        y = position.y
        z = position.z
        deltaX = motion.x
        deltaY = motion.y
        deltaZ = motion.z
        this.onGround = onGround
        this.isSprinting = isSprinting
        this.jumpDelay = jumpDelay
        horizontalCollision = false
        crouching = false
        sneaking = false
        landingFall = 0.0
        peakY = y
        if (onGround) findSupport(0.0, 0.0) else support.clear()
        groundWithoutBlocks = onGround && !hasSupport
        airSprint = isSprinting
        walked = 0f
        nextStep = 0
    }

    /**
     * Call on the game thread.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    public fun reset(player: Player) {
        reset(player.position(), player.deltaMovement, player.onGround(), player.isSprinting, player.noJumpDelay)
        horizontalCollision = player.horizontalCollision && !player.minorHorizontalCollision
        crouching = player.isCrouching
        sneaking = player.isShiftKeyDown
        player.mainSupportingBlockPos?.let { support.set(it.x, it.y, it.z) }
    }

    public fun copy(): PlayerMotion = copy(this)

    /**
     * A copy that looks at the blocks the way [other] does, so it runs on the thread of that one.
     *
     * @agent claude-opus-5-6
     */
    internal fun copy(other: PlayerMotion): PlayerMotion =
        PlayerMotion(other.terrain, traits, other.colliders).also { it.copyFrom(this) }

    /**
     * @agent gemini-4-neon
     */
    public fun copyFrom(other: PlayerMotion) {
        x = other.x
        y = other.y
        z = other.z
        deltaX = other.deltaX
        deltaY = other.deltaY
        deltaZ = other.deltaZ
        onGround = other.onGround
        horizontalCollision = other.horizontalCollision
        isSprinting = other.isSprinting
        landingFall = other.landingFall
        peakY = other.peakY
        jumpDelay = other.jumpDelay
        support.copyFrom(other.support)
        groundWithoutBlocks = other.groundWithoutBlocks
        crouching = other.crouching
        sneaking = other.sneaking
        airSprint = other.airSprint
        walked = other.walked
        nextStep = other.nextStep
    }

    /**
     * One tick with the [forward] and [strafe] keys (-1, 0 or 1, strafe positive to the left) relative to [yRot].
     *
     * @agent gemini-4-neon
     */
    public fun tick(yRot: Float, forward: Int, strafe: Int, jump: Boolean, sprint: Boolean, sneak: Boolean = false) {
        if (traits.mechanics == Mechanics.V1_8) {
            tick1_8(yRot, forward, strafe, jump, sprint, sneak)
        } else {
            tickModern(yRot, forward, strafe, jump, sprint, sneak)
        }
    }

    internal fun updateSupport(movement: Vec3) {
        if (!onGround) {
            support.clear()
            groundWithoutBlocks = false
            return
        }

        findSupport(0.0, 0.0)
        if (!hasSupport && !groundWithoutBlocks) {
            findSupport(movement.x, movement.z)
        }
        groundWithoutBlocks = !hasSupport
    }

    /**
     * Whether the player moves over the blocks around it as over stone. Of a block it just slid off, that is not known.
     *
     * @agent claude-opus-5-6
     */
    internal val isAmongPlain: Boolean
        get() = (!hasSupport || support.isUnder(x, z)) && colliders.isPlainAround(x, y, z)

    private fun findSupport(backX: Double, backZ: Double) = support.find(colliders, x, y, z, backX, backZ)

    /**
     * Whether the player stands on the block at [x] [y] [z], the one Entity.checkSupportingBlock picks.
     */
    public fun standsOn(x: Int, y: Int, z: Int): Boolean =
        onGround && hasSupport && supportX == x && supportY == y && supportZ == z

    /**
     * How far the player could still move, the shorter way, and keep its box on the block.
     */
    public fun footing(blockX: Int, blockY: Int, blockZ: Int): Double = footingAt(x, z, blockX, blockY, blockZ)

    /**
     * @agent claude-opus-5-6
     */
    internal fun footingAt(x: Double, z: Double, blockX: Int, blockY: Int, blockZ: Int): Double =
        colliders.footing(blockX, blockY, blockZ, x, z, HALF_WIDTH)

    public companion object {
        public const val HALF_WIDTH: Double = DEFAULT_BB_WIDTH.toDouble() / 2.0
        public const val AIR_SPEED: Float = 0.02f
        public const val SPRINT_AIR_SPEED: Float = 0.025999999f

        /**
         * @agent gemini-4-neon
         */
        @JvmField
        public val PLAIN_FRICTION: Float = Block.DEFAULT_FRICTION

        public const val INPUT_FRICTION: Float = 0.98f

        /**
         * What a tick of sprinting forward in the air adds to the speed.
         */
        internal const val SPRINT_AIR_ACCELERATION = SPRINT_AIR_SPEED * INPUT_FRICTION

        /**
         * What a sprint jump adds to the speed.
         */
        internal const val SPRINT_JUMP_PUSH = 0.2

        /**
         * Motion of a player standing still on the ground, which gravity keeps pulling down every tick.
         */
        @JvmField
        public val RESTING: Vec3 = Vec3(0.0, -DEFAULT_BASE_GRAVITY * BASE_VERTICAL_AIR_DRAG, 0.0)

        internal const val HEIGHT = DEFAULT_BB_HEIGHT.toDouble()
        internal const val STEP_HEIGHT = 0.6f
        internal const val JUMP_DELAY = 10
        private const val FEET_PROBE = 1.0E-3
    }

}
