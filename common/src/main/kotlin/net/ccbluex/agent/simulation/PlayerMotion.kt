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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_HEIGHT
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_WIDTH
import net.ccbluex.agent.world.entity.Entity.Companion.SWIMMING_BB_HEIGHT
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.Player

/**
 * A player walking, sprinting, sneaking, climbing, swimming and jumping, tick for tick as LivingEntity.aiStep moves it.
 * Lava, slow falling and the lower box of a crouching player are left out. Collisions come from [terrain], so unlike
 * [SimulatedPlayer] it runs off the game thread.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L87-L392)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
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

    /**
     * Block.fallDamageModifier of the block last landed on.
     *
     * @agent claude-opus-5-6
     */
    internal var landingModifier = 1f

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
    internal var isInWater = false
    internal var waterHeight = 0.0
    internal var eyeInWater = false
    internal var wasEyeInWater = false
    internal var isSwimming = false
    internal var swimmingPose = false

    internal val isUnderWater: Boolean
        get() = wasEyeInWater && isInWater

    internal val isInShallowWater: Boolean
        get() = isInWater && !isUnderWater

    internal val bbHeight: Double
        get() = if (swimmingPose) SWIMMING_HEIGHT else HEIGHT

    internal val boundingBox: AABB
        get() = boundingBoxAt(x, y, z)

    internal fun boundingBoxAt(x: Double, y: Double, z: Double): AABB =
        AABB(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + bbHeight, z + HALF_WIDTH)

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
        isInWater = false
        waterHeight = 0.0
        eyeInWater = false
        wasEyeInWater = false
        isSwimming = false
        swimmingPose = false
        landingFall = 0.0
        landingModifier = 1f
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
        isInWater = player.isInWater
        eyeInWater = player.isEyeInWater()
        wasEyeInWater = player.isUnderWater
        isSwimming = player.isSwimming
        swimmingPose = player.isSwimming
        waterHeight = if (isInWater) probeWaterHeight() else 0.0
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
        landingModifier = other.landingModifier
        peakY = other.peakY
        jumpDelay = other.jumpDelay
        support.copyFrom(other.support)
        groundWithoutBlocks = other.groundWithoutBlocks
        crouching = other.crouching
        sneaking = other.sneaking
        isInWater = other.isInWater
        waterHeight = other.waterHeight
        eyeInWater = other.eyeInWater
        wasEyeInWater = other.wasEyeInWater
        isSwimming = other.isSwimming
        swimmingPose = other.swimmingPose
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

    /**
     * @agent gemini-4-neon
     */
    internal fun updateSupport(moveX: Double, moveZ: Double) {
        if (!onGround) {
            support.clear()
            groundWithoutBlocks = false
            return
        }

        findSupport(0.0, 0.0)
        if (!hasSupport && !groundWithoutBlocks) {
            findSupport(moveX, moveZ)
        }
        groundWithoutBlocks = !hasSupport
    }

    /**
     * Whether the player moves over the blocks around it as over stone. Of a block it just slid off, that is not known.
     *
     * @agent claude-opus-5-6
     */
    internal val isAmongPlain: Boolean
        get() = isPlainIn(surroundings())

    /**
     * Cached block surroundings around the player's feet box.
     *
     * @agent gemini-4-neon
     */
    internal fun surroundings(): Surroundings =
        colliders.around(Mth.floor(x - HALF_WIDTH), Mth.floor(y), Mth.floor(z - HALF_WIDTH))

    /**
     * Whether the player moves over plain blocks given its cached [surroundings].
     *
     * @agent gemini-4-neon
     */
    internal fun isPlainIn(surroundings: Surroundings): Boolean =
        (!hasSupport || support.isUnder(x, z)) && surroundings.isPlain

    /**
     * Whether the player currently occupies a climbable block (modern mechanics only).
     *
     * @agent gemini-4-neon
     */
    internal val isOnClimbable: Boolean
        get() = traits.mechanics != Mechanics.V1_8 && !isAmongPlain && onClimbable()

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
        internal const val SWIMMING_HEIGHT = SWIMMING_BB_HEIGHT.toDouble()
        internal const val STEP_HEIGHT = 0.6f
        internal const val JUMP_DELAY = 10
        private const val FEET_PROBE = 1.0E-3
    }

}
