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

package net.ccbluex.agent.skills.eat

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.FED
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.bestFoodSlot
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.fight.RuledFight
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.healthShare
import net.ccbluex.agent.world.item.ItemStack
import java.util.EnumMap
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom

/**
 * The built-in [Eat]. Each tick without a meal under way it picks the [Meal] of highest priority that is due, ready
 * and at hand, selects it and uses it: held until eaten, clicked, or thrown at the feet. It leaves the hand to the
 * fight while that heals, and waits while a container is open, or for a meal from outside the hotbar until the player
 * stands still. In a fight it heals only as [fightAllowsHeal] says.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Eating : Eat {

    private val readyAt = EnumMap<Meal, Long>(Meal::class.java)

    private var meal: Meal? = null
    private var hotbar = 0
    private var item = ItemStack.EMPTY
    private var since = 0L
    private var started = false
    private var xRot = 0f
    private var startFood = 0
    private var startHealth = 0f
    private var startCount = 0

    /**
     * Eating food up to [FED] once hunger got to [Eat.HUNGRY], or while hurt, as health comes back only from there.
     */
    private var feeding = false
    private var due = false

    override val wantsToEat: Boolean
        get() = meal != null || due

    override fun tick(agent: Agent) {
        if (meal != null) {
            continueMeal(agent)
            return
        }
        val body = agent.body
        due = false
        if (agent.skills.fight?.isHealing == true || body.containerMenu != null || body.isUsingItem) {
            return
        }

        val player = body.player
        val inventory = player.inventory
        for (next in BY_PRIORITY) {
            if (agent.ticks < (readyAt[next] ?: 0L) || !isWanted(next, agent)) continue
            val slot = if (next == Meal.FOOD) inventory.bestFoodSlot() else inventory.slotOf(next::matches)
            if (slot < 0) continue
            due = true
            if (!Inventory.isHotbarSlot(slot) && !agent.navigator.canClickInventory) {
                agent.takeMovement()
                return
            }
            start(agent, next, slot)
            return
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun isWanted(meal: Meal, agent: Agent): Boolean {
        val player = agent.body.player
        val heal = agent.personality.fighting.heal
        val share = (player.health + player.absorptionAmount) / player.maxHealth
        if (meal != Meal.FOOD && !fightAllowsHeal(agent)) return false
        return when (meal) {
            Meal.SPLASH_HEAL -> share < Meal.SPLASH_SHARE * heal
            Meal.SOUP -> player.healthShare <= 0.6f * heal.toFloat()
            Meal.GOLDEN_APPLE ->
                (player.healthShare < 0.5f || share < Meal.GAPPLE_SHARE * heal) && !Meal.stillBuffed(player)
            Meal.FOOD -> {
                val hunger = player.foodData.foodLevel
                if (hunger >= FED) feeding = false
                val heals = player.health < player.maxHealth && hunger < FED
                agent.skills.fight?.target == null && (hunger <= Eat.HUNGRY || feeding && hunger < FED || heals)
            }
        }
    }

    /** @agent gemini-4-neon */
    private fun start(agent: Agent, meal: Meal, slot: Int) {
        this.meal = meal
        val player = agent.body.player
        item = player.inventory.getItem(slot).copy()
        startFood = player.foodData.foodLevel
        startHealth = player.health + player.absorptionAmount
        startCount = item.count
        hotbar = agent.body.hold(slot)
        since = agent.ticks
        started = false
        xRot = ThreadLocalRandom.current().nextDouble(THROW_X_ROT_MIN, THROW_X_ROT_MAX).toFloat()
        if (meal == Meal.FOOD) feeding = true
        agent.decide(
            "Eat ${meal.name.lowercase(Locale.ROOT)}",
            meal.priority.toDouble(),
            "hp ${player.health}",
        )
    }

    /** @agent gemini-4-neon */
    private fun continueMeal(agent: Agent) {
        val meal = meal ?: return
        val body = agent.body
        val age = agent.ticks - since
        if (!meal.matches(body.player.inventory.getItem(hotbar)) && !started) {
            finish(agent, eaten = false)
            return
        }
        body.selectHotbarSlot(hotbar)
        if (age < 1) return

        val use = if (meal == Meal.SOUP && !isInstantSoup(agent)) Meal.Use.HOLD else meal.use
        when (use) {
            Meal.Use.HOLD -> continueHoldMeal(agent, age)
            Meal.Use.CLICK -> finish(agent, eaten = body.useItem(InteractionHand.MAIN_HAND))
            Meal.Use.THROW_DOWN -> {
                body.look(ViewRotation(body.player.yRot, xRot), LookPurpose.STEER)
                if (body.sentRotation.xRot >= xRot - AIM_TOLERANCE || age >= THROW_TICKS) {
                    finish(agent, eaten = body.useItem(InteractionHand.MAIN_HAND))
                }
            }
        }
    }

    /** @agent claude-opus-5-6 */
    private fun continueHoldMeal(agent: Agent, age: Long) {
        val body = agent.body
        if (item.consumeTicks == 0) {
            finish(agent, eaten = body.useItem(InteractionHand.MAIN_HAND))
            return
        }
        if (body.isUsingItem) {
            started = true
        } else if (started) {
            finish(agent, eaten = hasConsumed(agent))
            return
        } else if (age > START_TICKS) {
            finish(agent, eaten = false)
            return
        } else {
            body.startUsingItem(InteractionHand.MAIN_HAND)
        }
        if (age > item.consumeTicks + LATE_TICKS) finish(agent, eaten = hasConsumed(agent))
    }

    private fun isInstantSoup(agent: Agent): Boolean =
        (agent.skills.fight as? RuledFight)?.rules?.instantSoup == true

    private fun hasConsumed(agent: Agent): Boolean {
        val player = agent.body.player
        val current = player.inventory.getItem(hotbar)
        val stackDropped = current.isEmpty && startCount == 1 ||
            ItemStack.isSameItemSameComponents(current, item) && current.count < startCount
        return stackDropped ||
            player.foodData.foodLevel > startFood ||
            player.health + player.absorptionAmount > startHealth
    }

    private fun finish(agent: Agent, eaten: Boolean) {
        val meal = meal ?: return
        this.meal = null
        due = false
        agent.body.releaseHotbarSlot()
        readyAt[meal] = agent.ticks + if (eaten) meal.cooldown else maxOf(meal.cooldown, RETRY_TICKS)
        if (eaten) {
            agent.listener.ate(item)
        } else {
            agent.logger.debug("Gave up on {}", item.item)
        }
    }

    private companion object {
        val BY_PRIORITY = Meal.entries.sortedByDescending { it.priority }

        /**
         * The use has to show this long after the slot was selected, else the meal is given up.
         */
        const val START_TICKS = 6

        /**
         * How much later than the item takes the server may answer.
         */
        const val LATE_TICKS = 18
        const val RETRY_TICKS = 40

        const val THROW_X_ROT_MIN = 80.0
        const val THROW_X_ROT_MAX = 90.0
        const val THROW_TICKS = 6
        const val AIM_TOLERANCE = 5f
    }
}

/**
 * A target farther than this cannot hit the agent while it eats a golden apple.
 */
private const val SAFE_DISTANCE = 6.0

/**
 * Whether the agent's fight lets a heal start now: without a target, or once the target is out of reach. Eating takes
 * the hand off the fight for over 1.5 seconds, which a target in reach turns into free hits even in a trade the agent
 * loses, so the fight's own heal skills back off, wall in or pearl away before they eat.
 *
 * @agent claude-opus-5-5
 */
internal fun fightAllowsHeal(agent: Agent): Boolean {
    val target = agent.skills.fight?.target ?: return true
    return target.distanceTo(agent.body.player) > SAFE_DISTANCE
}
