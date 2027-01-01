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

import com.mojang.authlib.GameProfile
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import java.util.UUID

/** @agent claude-opus-5-6 */
internal class Actor(level: Level, name: String, id: UUID, private val oldCombat: Boolean) :
    Player(level, GameProfile(id, name)) {

    var attackDelay = 5f
    val ticksLeft: Int get() = useItemRemaining
    var lastDamage: Float
        get() = lastHurt
        set(value) {
            lastHurt = value
        }

    override fun gameMode(): GameType = GameType.SURVIVAL

    override fun getCurrentItemAttackStrengthDelay(): Float = attackDelay

    fun use(hand: InteractionHand) {
        useItem = getItemInHand(hand)
        useItemRemaining = useItem.getUseDuration(this)
        setLivingEntityFlag(LIVING_ENTITY_FLAG_IS_USING, true)
        setLivingEntityFlag(LIVING_ENTITY_FLAG_OFF_HAND, hand == InteractionHand.OFF_HAND)
    }

    private var saturation = 5f
    private var exhaustion = 0f
    private var healing = 0

    fun pass() {
        digest()
        attackStrengthTicker++
        if (isUsingItem) useItemRemaining--
        if (hurtTime > 0) hurtTime--
        if (damageCooldownTime > 0) damageCooldownTime--
        cooldowns.tick()
        for (effect in activeEffects.toList()) {
            if (effect.`is`(MobEffects.REGENERATION) && effect.duration % (50 shr effect.amplifier) == 0) heal(1f)
            effect.tickClient()
            if (effect.duration <= 0) removeEffect(effect.effect)
        }
    }

    private fun digest() {
        starve()
        val quick = !oldCombat && saturation > 0f && foodData.foodLevel >= 20
        healing = if (health < maxHealth && foodData.foodLevel >= 18) healing + 1 else 0
        if (healing < if (quick) 10 else 80) return
        healing = 0
        val spent = if (quick) minOf(saturation, 6f) else if (oldCombat) 3f else 6f
        heal(if (quick) spent / 6f else 1f)
        exhaustion += spent
    }

    private fun starve() {
        if (isSprinting) exhaustion += 0.1f * deltaMovement.horizontalDistance().toFloat()
        if (exhaustion <= 4f) return
        exhaustion -= 4f
        if (saturation > 0f) saturation = maxOf(saturation - 1f, 0f) else foodData.foodLevel--
    }

    override fun causeFoodExhaustion(amount: Float) {
        exhaustion += amount
    }
}
