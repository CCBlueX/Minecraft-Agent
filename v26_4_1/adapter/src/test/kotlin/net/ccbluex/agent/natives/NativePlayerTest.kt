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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.nativeRegistry
import net.ccbluex.agent.v26_4_1.motionTraits
import net.ccbluex.agent.v26_4_1.putChunk
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toNative
import net.ccbluex.agent.world.Input
import net.minecraft.core.Holder
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.io.path.Path
import kotlin.random.Random
import kotlin.test.assertEquals

/**
 * Plays random keys through the native tick and the game's own, which have to agree to the last bit.
 *
 * @agent claude-opus-5-6
 */
class NativePlayerTest {

    companion object {
        private const val RUNS = 60
        private const val TICKS = 150

        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val registry by lazy { nativeRegistry() }
        private val EFFECTS: List<Pair<Holder<MobEffect>, Int>?> = listOf(
            null, null, null,
            MobEffects.SPEED to 1, MobEffects.SPEED to 4, MobEffects.SLOWNESS to 1, MobEffects.JUMP_BOOST to 1,
            MobEffects.JUMP_BOOST to 3, MobEffects.SLOW_FALLING to 0, MobEffects.LEVITATION to 1,
            MobEffects.DOLPHINS_GRACE to 0, MobEffects.WEAVING to 0,
        )
        private val ATTRIBUTES: List<Pair<Holder<Attribute>, Double>?> = listOf(
            null, null, null, null,
            Attributes.STEP_HEIGHT to 1.0, Attributes.GRAVITY to 0.04, Attributes.BOUNCINESS to 0.7,
            Attributes.FRICTION_MODIFIER to 0.5, Attributes.AIR_DRAG_MODIFIER to 0.4,
            Attributes.WATER_MOVEMENT_EFFICIENCY to 0.66, Attributes.MOVEMENT_EFFICIENCY to 1.0,
            Attributes.SNEAKING_SPEED to 0.75, Attributes.JUMP_STRENGTH to 0.8, Attributes.MOVEMENT_SPEED to 0.2,
            Attributes.SCALE to 0.6, Attributes.SCALE to 1.7,
        )
    }

    @ParameterizedTest
    @EnumSource(Course::class)
    fun `moves as the game does`(course: Course) {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        repeat(RUNS) { seed -> play(course, seed) }
    }

    private fun play(course: Course, seed: Int) {
        val random = Random(seed)
        val level = TestLevel(course.world(random), isClientSide = true)
        val start = Vec3(random.nextDouble(-5.0, 5.0), 6.0, random.nextDouble(-5.0, 5.0))
        val source = level.player(start)
        source.setOnGround(false)
        EFFECTS.random(random)?.let { (effect, amplifier) ->
            source.addEffect(MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, amplifier))
        }
        ATTRIBUTES.random(random)?.let { (attribute, value) -> source.getAttribute(attribute)?.baseValue = value }
        source.refreshDimensions()
        if (random.nextInt(4) == 0) source.setItemSlot(EquipmentSlot.FEET, ItemStack(Items.LEATHER_BOOTS))
        level.toNative(registry).use { world ->
            for (x in -1..0) for (z in -1..0) world.putChunk(level.getChunk(x, z))
            world.region(BlockPos(-16, 0, -16), BlockPos(15, 255, 15)).use { region ->
                val native = source.toNative()
                val game = SimulatedPlayer.fromPlayer(source, SimulatedInput(Input.EMPTY), continuesTick = false)
                var input = NativeInput(Input.EMPTY, 0f)
                repeat(TICKS) { tick ->
                    if (random.nextInt(5) == 0) input = randomInput(random)
                    val before = describe(game)
                    val traits = game.motionTraits().copy(sprintWindow = 0)
                    game.input = SimulatedInput(
                        input.keys,
                        forceStayOnGroundSurface = input.ledgeStop == LedgeStop.ALWAYS,
                        ignoresEdgeBackOff = input.ledgeStop == LedgeStop.NEVER,
                    )
                    game.yRot = input.yRot
                    game.xRot = input.xRot
                    region.tick(native, traits, listOf(input))
                    game.tick()
                    assertEquals(
                        describe(game), describe(native),
                        "$course, seed $seed, tick $tick with $input\nfrom $before",
                    )
                }
            }
        }
    }

    private fun randomInput(random: Random): NativeInput {
        val isForward = random.nextInt(4) != 0
        return NativeInput(
            Input(
                forward = isForward,
                backward = !isForward && random.nextBoolean(),
                left = random.nextInt(4) == 0,
                right = random.nextInt(4) == 0,
                jump = random.nextInt(3) == 0,
                shift = random.nextInt(5) == 0,
                sprint = random.nextBoolean(),
            ),
            yRot = random.nextFloat() * 360f - 180f,
            xRot = random.nextFloat() * 180f - 90f,
            ledgeStop = if (random.nextInt(6) == 0) LedgeStop.entries.random(random) else LedgeStop.SNEAKING,
        )
    }

    private fun describe(player: Player) = listOf(
        player.position().toAgent(), player.deltaMovement.toAgent(), player.onGround(), player.horizontalCollision,
        player.minorHorizontalCollision, player.isSprinting, player.isSwimming, player.fallDistance,
        when (player.pose) {
            Pose.CROUCHING -> NativePose.CROUCHING
            Pose.SWIMMING -> NativePose.SWIMMING
            else -> NativePose.STANDING
        },
    )

    private fun describe(player: NativePlayer) = listOf(
        player.pos, player.deltaMovement, player.onGround, player.horizontalCollision,
        player.minorHorizontalCollision, player.isSprinting, player.isSwimming, player.fallDistance, player.pose,
    )
}
