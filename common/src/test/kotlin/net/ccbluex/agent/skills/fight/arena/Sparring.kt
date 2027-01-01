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

package net.ccbluex.agent.skills.fight.arena

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.picks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.fight.Fight
import net.ccbluex.agent.skills.fight.isOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** @agent claude-opus-5-6 */
internal class Sparring(
    private val arena: Arena,
    private val body: Fighter,
    private val skillLevel: SkillLevel,
    private val random: Random,
) : Fight {

    override var target: LivingEntity? = null
        private set
    override val isHealing: Boolean get() = body.isUsingItem
    private val player: Player get() = body.player
    private val seen = ArrayDeque<Vec3>()
    private var strafe = 0
    private var strafeUntil = 0L
    private var releaseUntil = 0L
    private var nextClick = 0L
    private var reach = 0.0

    override fun engage(target: LivingEntity) = Unit

    override fun disengage() = Unit

    override fun tick(agent: Agent) {
        val foe = body.level.players()
            .filter { agent.senses?.isOpponent(it) == true }
            .minByOrNull { it.distanceToSqr(player) } ?: return
        if (foe !== target) seen.clear()
        target = foe
        seen.addLast(foe.position())
        if (seen.size > LAG) seen.removeFirst()
        aim(foe)
        if (heals()) return
        hold { damage(it) }
        val distance = hypot(foe.x - player.x, foe.z - player.z)
        if (distance > WALK_RANGE || !player.hasLineOfSight(foe)) {
            agent.walkTo(foe.position(), 2.0)
            return
        }
        agent.press(keys(distance), exact = false)
        attack(foe)
    }

    private fun aim(foe: LivingEntity) {
        val eye = player.eyePosition
        val to = seen.first().add(0.0, foe.bbHeight * 0.75, 0.0).subtract(eye)
        val look = ViewRotation.fromVector(to)
        val noise = skillLevel.noise * 0.5
        val yRot = (look.yRot + random.nextGaussian() * noise).toFloat()
        body.look(ViewRotation(yRot, (look.xRot + random.nextGaussian() * noise).toFloat()), LookPurpose.AIM)
    }

    private fun keys(distance: Double): Input {
        if (arena.tick >= strafeUntil) {
            strafe = if (random.nextDouble() < skillLevel.strafe) random.nextInt(3) - 1 else 0
            strafeUntil = arena.tick + random.nextInt(10, 40)
        }
        val side = if (distance < STRAFE_RANGE) strafe else 0
        val forward = if (arena.tick < releaseUntil) 0 else 1
        val yaw = Math.toRadians(body.sentRotation.yRot.toDouble())
        val x = side * cos(yaw) - forward * sin(yaw)
        val z = forward * cos(yaw) + side * sin(yaw)
        val isSafe = player.onGround().not() || hypot(x, z) < 0.1 || EDGE_STEPS.all { step ->
            hasFloor(player.x + x / hypot(x, z) * step, player.z + z / hypot(x, z) * step)
        }
        if (!isSafe) return Input.EMPTY.copy(sneak = true, backward = !hasFloor(player.x, player.z))
        return Input.EMPTY.copy(
            forward = forward > 0, left = side > 0, right = side < 0, sprint = forward > 0,
            jump = player.horizontalCollision && player.onGround(),
        )
    }

    private fun hasFloor(x: Double, z: Double): Boolean {
        val feet = BlockPos.containing(x, player.y, z)
        return (0..DROP).any { !arena.isFree(feet.below(it)) }
    }

    private fun attack(foe: LivingEntity) {
        if (reach == 0.0) reach = body.maxAttackReach * skillLevel.reach - random.nextDouble() * skillLevel.spread
        val isReady = if (body.isCombat1_8) arena.tick >= nextClick else body.attackStrength >= skillLevel.strength
        if (!isReady || arena.tick < nextClick || !body.picks(foe, reach)) return
        reach = 0.0
        nextClick = arena.tick + if (body.isCombat1_8) random.nextLong(2, 5) else 1L
        if (random.nextDouble() < skillLevel.miss) return body.swing(InteractionHand.MAIN_HAND)
        body.attack(foe)
        if (random.nextDouble() < skillLevel.technique) releaseUntil = arena.tick + 2
    }

    private fun heals(): Boolean {
        if (body.isUsingItem) return true
        if (player.health > HURT) return false
        return when {
            hold { if (it.isOf(Items.MUSHROOM_STEW)) 1.0 else 0.0 } -> body.useItem(InteractionHand.MAIN_HAND)
            hold { if (it.isOf(Items.GOLDEN_APPLE)) 1.0 else 0.0 } -> body.startUsingItem(InteractionHand.MAIN_HAND)
            else -> false
        }
    }

    private fun hold(worth: (ItemStack) -> Double): Boolean {
        val slot = (0..8).maxBy { worth(player.inventory.getItem(it)) }
        if (worth(player.inventory.getItem(slot)) <= 0.0) return false
        body.selectHotbarSlot(slot)
        return true
    }

    private fun damage(stack: ItemStack): Double =
        if (stack.isEmpty) 0.0 else stack.computeAttribute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND) - 1.0

    private companion object {
        const val LAG = 3
        const val WALK_RANGE = 8.0
        const val STRAFE_RANGE = 4.5
        const val HURT = 8f
        const val DROP = 3
        val EDGE_STEPS = listOf(0.5, 1.2)
    }
}
