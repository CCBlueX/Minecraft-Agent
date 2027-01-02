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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.picks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Animal
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Sheep
import net.ccbluex.agent.world.item.DyeColor
import net.ccbluex.agent.world.item.Items

/**
 * Hunts the nearest grown animal of [prey] within 32 blocks that no player keeps and that stands clear of powder
 * snow, where a chase sinks in and freezes, and of lava, where the chase and the drops burn; for wool, sheep of the
 * colour it carries most come first, so the wool makes a bed. With none in reach it explores. Whether it got the
 * animal, or somewhere new to look.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.huntFor(prey: Prey): Boolean {
    val player = body.player
    val level = body.level
    val animals = level.getEntitiesOfClass(Animal::class.java, player.boundingBox.inflate(32.0)) { animal ->
        val box = BlockPos.betweenClosed(
            animal.blockPosition().offset(-2, -1, -2),
            animal.blockPosition().offset(2, 0, 2),
        )
        animal.isAlive && !animal.isBaby && prey.matches(animal) && !isLivestock(animal) &&
            box.none { pos ->
                level.getBlockState(pos).let { state -> state.`is`(Blocks.POWDER_SNOW) || state.`is`(Blocks.LAVA) }
            }
    }
    val inventory = player.inventory
    val colour = DyeColor.entries.maxBy { inventory.countItem(Items.WOOL[it.ordinal]) }
        .takeIf { inventory.countItem(Items.WOOL[it.ordinal]) > 0 }
    val animal = animals.minByOrNull { animal ->
        val other = colour != null && animal is Sheep && animal.color != colour
        animal.distanceTo(player) + if (other) 24f else 0f
    } ?: return explore()
    listener.step("hunting ${animal.typeId.removePrefix("minecraft:")} at ${animal.blockPosition().toShortString()}")
    return hunt(animal)
}

/**
 * Kills [animal] for what it drops and picks that up: walks up with the best weapon carried and hits it on a full
 * charge once the look the server has meets its hitbox, as a player hunts. False when it got away or [limitTicks]
 * passed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.hunt(animal: LivingEntity, limitTicks: Int = 600): Boolean {
    skills.fight?.disengage()
    val weapon = body.player.inventory.bestSlot(GearScore::weaponScore)
    try {
        val hotbar = if (weapon >= 0) hold(weapon) else -1
        tickUntil { ticks ->
            val player = body.player
            if (!animal.isAlive || ticks >= limitTicks || !player.isAlive) return@tickUntil true
            tickHuntStep(animal, hotbar)
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
    if (animal.isAlive) return false
    waitTicks(25)
    pickUpItems(animal.position())
    return true
}

/**
 * One tick of hunting [animal] with the item in [hotbar], or whatever is in hand when that is -1: walks up, and hits
 * it on a full charge once the look the server has meets its hitbox.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.tickHuntStep(animal: LivingEntity, hotbar: Int) {
    val player = body.player
    if (hotbar >= 0) body.selectHotbarSlot(hotbar)
    val dist = player.distanceTo(animal)
    if (dist <= body.maxAttackReach && player.hasLineOfSight(animal)) {
        if (dist > 1.5f) {
            val move = getDirectionalInputTowards(animal.position().subtract(player.position()), body.inputYRot)
            press(move, exact = false)
        } else {
            takeMovement()
        }
    } else {
        walkTo(animal.position(), 1.5)
    }
    val aim = ViewRotation.fromVector(animal.boundingBox.center.subtract(player.eyePosition))
    body.look(aim, LookPurpose.AIM)
    if (body.attackStrength >= 0.95f && body.picks(animal, body.maxAttackReach) && navigator.canHit(animal)) {
        body.attack(animal)
    }
}
