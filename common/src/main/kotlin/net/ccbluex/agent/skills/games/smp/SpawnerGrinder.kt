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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

internal val GRINDER_DROPS: Set<Item> = setOf(
    Item.of("bone"), Item.of("gunpowder"), Item.of("rotten_flesh"), Item.of("string"),
    Item.of("spider_eye"), Item.of("arrow"), Item.of("gold_nugget"),
    Items.BLAZE_ROD, Items.ENDER_PEARL, Items.IRON_INGOT,
)

internal val LOOTING: Enchantment = Enchantment.of("looting")

private val SPAWNER = Block.of("spawner")
private const val SAFE_HEALTH = 10f

private fun Session.spawners(): List<BlockPos> = stationsNear(center, 5) { _, state -> state.`is`(SPAWNER) }

private fun Session.mobsAt(spawners: List<BlockPos>): List<LivingEntity> = spawners
    .flatMap { spawner ->
        agent.body.level.getEntitiesOfClass(LivingEntity::class.java, AABB(spawner).inflate(8.0, 4.0, 8.0)) {
            it is Enemy && it !is Creeper && it.isAlive
        }
    }
    .distinctBy { it.id }
    .sortedBy { it.distanceTo(agent.body.player) }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.hasGrinderWork(): Boolean {
    if (agent.body.player.inventory.freeSlots <= 1) return false
    val spawners = spawners()
    return spawners.isNotEmpty() && (mobsAt(spawners).isNotEmpty() || hopperChests(center).isNotEmpty())
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.shouldHuntAtSpawner(): Boolean {
    val player = agent.body.player
    if (player.health < SAFE_HEALTH || lootingWeapon() < 0) return false
    val near = agent.body.level.getEntitiesOfClass(Enemy::class.java, player.boundingBox.inflate(10.0)) { it.isAlive }
    return near.isNotEmpty() && near.none { it is Creeper } && spawners().isNotEmpty()
}

/**
 * The slot of the weapon with the most looting, the stronger one of two alike; -1 for none.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Session.lootingWeapon(): Int {
    val stacks = agent.body.player.inventory.stacks
    return stacks.indices
        .filter { GearScore.weaponScore(stacks[it]) > 0.0 }
        .maxWithOrNull(
            compareBy<Int>({ stacks[it].getEnchantmentLevel(LOOTING) }, { GearScore.weaponScore(stacks[it]) }),
        ) ?: -1
}

/**
 * Kills what the spawners made, empties the chests below and packs the goods; how much of all that it did.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.sweepGrinder(): Int {
    val around = center
    val mobs = mobsAt(spawners()).take(4)
    val killed = if (mobs.isEmpty() || !canFight()) 0 else killAll(mobs)
    record(Stat.MOBS_KILLED, killed)
    val collected = emptyHopperChests(around)
    val packed = if (options.stash.packShulkers) packGoods() else 0
    if (packed > 0) {
        record(Stat.SHULKER_ITEMS_PACKED, packed)
        bases.stashed(packed)
        farming.packedAt = ticks
        farming.shiftsWhenPacked = trader.market.multiplierShifts
    }
    return killed + collected + packed
}

private fun Session.canFight(): Boolean = !abort.asBoolean && agent.body.player.health >= SAFE_HEALTH

private suspend fun Session.killAll(mobs: List<LivingEntity>): Int = try {
    lootingWeapon().takeIf { it >= 0 }?.let { agent.hold(it) }
    mobs.count { mob ->
        tickConditional(24) {
            val isOver = !mob.isAlive || !canFight()
            if (!isOver) strike(mob)
            isOver
        }
        !mob.isAlive
    }
} finally {
    agent.body.releaseHotbarSlot()
}

private fun Session.strike(mob: LivingEntity) {
    val body = agent.body
    if (mob.distanceTo(body.player) > 3.2 || !agent.navigator.canHit(mob)) {
        agent.walkTo(mob.position(), 2.0)
        return
    }
    body.look(body.player.eyePosition.rotationTo(mob.eyePosition), LookPurpose.AIM)
    if (body.isCombat1_8 || body.attackStrength >= 0.9f) body.attack(mob)
}

private suspend fun Session.packGoods(): Int {
    val inventory = agent.body.player.inventory
    if (abort.asBoolean || inventory.stacks.count { it.item in GOODS } < 2) return 0
    return atPlacedShulker(inventory.emptyShulkerSlot()) { menu ->
        agent.depositStacks(menu, abort) { it.item.item in GOODS }
    }
}
