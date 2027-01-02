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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.natives.USE_FLAGS
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.UseEffects
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A player moves by its own attributes, effects and item.
 *
 * @agent claude-opus-5-6
 */
class MotionTraitsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val level = TestLevel(TestWorld.flat())
    private val player = level.player(TestWorld.feet(0, 1, 0))
    private val plain = player.motionTraits()

    private fun infinite(effect: Holder<MobEffect>, amplifier: Int = 0) =
        player.addEffect(MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, amplifier))

    @Test
    fun `a plain player has the defaults`() {
        assertEquals(MotionTraits.DEFAULT, plain)
        player.isSprinting = true
        assertEquals(MotionTraits.DEFAULT, player.motionTraits())
    }

    @Test
    fun attributes() {
        val changes = mapOf(
            Attributes.GRAVITY to 0.04, Attributes.STEP_HEIGHT to 1.5, Attributes.SCALE to 0.5,
            Attributes.JUMP_STRENGTH to 0.5, Attributes.SAFE_FALL_DISTANCE to 10.0,
            Attributes.FALL_DAMAGE_MULTIPLIER to 0.25, Attributes.MOVEMENT_SPEED to 0.2,
            Attributes.SUBMERGED_MINING_SPEED to 1.0, Attributes.OXYGEN_BONUS to 3.0,
        )
        for ((attribute, value) in changes) player.getAttribute(attribute)?.baseValue = value
        val changed = plain.copy(
            walkingSpeed = 0.2f, sprintingSpeed = (0.2 * (1 + 0.3f.toDouble())).toFloat(), jumpStrength = 0.5f,
            stepHeight = 1.5f, gravity = 0.04, safeFallDistance = 10.0, fallDamageMultiplier = 0.25, scale = 0.5f,
            submergedMiningSpeed = 1f, airPerTick = 0.25f,
        )
        assertEquals(changed, player.motionTraits())
        player.isSprinting = true
        assertEquals(changed, player.motionTraits())
    }

    @Test
    fun effects() {
        infinite(MobEffects.BLINDNESS)
        infinite(MobEffects.SLOW_FALLING)
        infinite(MobEffects.JUMP_BOOST, 1)
        infinite(MobEffects.LEVITATION, 2)
        infinite(MobEffects.WATER_BREATHING)
        val changed = plain.copy(
            canSprint = false, hasSlowFalling = true, jumpBoost = 0.2f, safeFallDistance = 5.0, levitation = 2,
            airPerTick = 0f,
        )
        assertEquals(changed, player.motionTraits())
    }

    @Test
    fun `a player nothing hurts needs no air`() {
        player.abilities.invulnerable = true
        assertEquals(plain.copy(airPerTick = 0f), player.motionTraits())
    }

    @Test
    fun `hunger ends a sprint unless a player may fly`() {
        player.foodData.foodLevel = 6
        assertEquals(plain.copy(canSprint = false), player.motionTraits())
        player.abilities.mayfly = true
        assertEquals(plain, player.motionTraits())
    }

    @Test
    fun `the item in use sets the pace`() {
        val player = TestLevel(TestWorld.flat(), isClientSide = true).player(TestWorld.feet(0, 1, 0))
        val bread = ItemStack(Items.BREAD)
        bread.set(DataComponents.USE_EFFECTS, UseEffects(true, true, 0.75f))
        player.setItemInHand(InteractionHand.MAIN_HAND, bread)
        player.entityData.set(USE_FLAGS, 1)
        assertEquals(plain.copy(itemUse = MotionTraits.ItemUse(0.75f, canSprint = true)), player.motionTraits())
    }

    @Test
    fun `a zombie has its own`() {
        val zombie = Zombie(EntityTypes.ZOMBIE, level)
        zombie.getAttribute(Attributes.GRAVITY)?.baseValue = 0.02
        val traits = zombie.motionTraits()
        assertEquals(0.02, traits.gravity)
        assertEquals(0.23f, traits.walkingSpeed)
        assertEquals(0f, traits.airPerTick, "the undead breathe under water")
    }
}
