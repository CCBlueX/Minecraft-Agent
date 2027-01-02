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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.LivingEntity as McLivingEntity
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.entity.monster.skeleton.Skeleton as McSkeleton
import net.minecraft.world.entity.monster.zombie.Zombie as McZombie
import net.minecraft.world.item.ItemStack as McItemStack
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hits on players and mobs, shields, mending, elytra flight and falls into the void.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpCombat(private val server: MockSmpServer) {

    var isCombat1_8: Boolean = false
    var simulateVoidDeath: Boolean = false

    val attackWeaponsLog = ArrayList<Item>()
    var shieldsBrokenCount = 0
    var followUpSwordHits = 0
    var blazesKilled = 0
    var grinderMobsKilled = 0
    var rocketsFired = 0
    var xpBottlesUsed = 0
    var voidDeaths = 0

    private val player get() = server.mcPlayer

    fun tick() {
        if (!simulateVoidDeath || player.y > -10.0) return
        voidDeaths++
        server.simulateDeath()
        val respawn = server.serverHome ?: BlockPos(300, 10, 300)
        player.snapTo(respawn.x + 0.5, respawn.y.toDouble(), respawn.z + 0.5, 0f, 0f)
        player.setOnGround(true)
    }

    fun attack(target: Entity) {
        val weapon = player.inventory.selectedItem
        attackWeaponsLog += weapon.item.toAgent()
        if (target is Player) {
            server.level.players().firstOrNull { it.scoreboardName == target.scoreboardName }
                ?.let { hitPlayer(it, weapon) }
        } else {
            (server.level.getEntity(target.id) as? McLivingEntity)?.takeIf { it.isAlive }?.let { hitMob(it, weapon) }
        }
    }

    private fun hitPlayer(enemy: McLivingEntity, weapon: McItemStack) {
        val held = weapon.toAgent()
        val isBlocking = enemy.isBlocking || enemy.isUsingItem && enemy.useItem.item.toAgent() == Items.SHIELD
        if (isBlocking) {
            if (held.`is`(ItemTags.AXES)) {
                enemy.stopUsingItem()
                shieldsBrokenCount++
            }
        } else if (held.`is`(ItemTags.SWORDS) || held.`is`(Items.MACE)) {
            followUpSwordHits++
            enemy.health = (enemy.health - 7f).coerceAtLeast(1f)
        }
    }

    private fun hitMob(mob: McLivingEntity, weapon: McItemStack) {
        val drop = when (mob) {
            is McBlaze -> Items.BLAZE_ROD
            is McSkeleton -> Items.BONE
            is McZombie -> Items.ROTTEN_FLESH
            else -> return
        }
        mob.health = (mob.health - 10f).coerceAtLeast(0f)
        if (mob.health > 0f) return
        mob.discard()
        if (mob is McBlaze) blazesKilled++ else grinderMobsKilled++
        server.giveItem(drop, 2 + weapon.toAgent().getEnchantmentLevel(Enchantments.LOOTING))
    }

    fun throwExperienceBottle(held: McItemStack): Boolean {
        if (held.item.toAgent() != Items.EXPERIENCE_BOTTLE) return false
        held.shrink(1)
        xpBottlesUsed++
        ARMOR_SLOTS.map(player::getItemBySlot)
            .filter { it.damageValue > 0 && it.toAgent().hasMending }
            .maxByOrNull { it.damageValue }
            ?.let { it.damageValue = (it.damageValue - 16).coerceAtLeast(0) }
        return true
    }

    fun fly(input: Input): Boolean {
        if (player.getItemBySlot(McEquipmentSlot.CHEST).item.toAgent() != Items.ELYTRA) return false
        when {
            player.isFallFlying && !player.onGround() -> glide()
            !input.jump -> return false
            player.onGround() -> {
                player.snapTo(player.x, player.y + 1.3, player.z, player.yRot, player.xRot)
                player.setOnGround(false)
            }
            else -> player.startFallFlying()
        }
        return true
    }

    private fun glide() {
        val (x, z) = server.ahead(0.8)
        val isOverGround = !server.world.getBlockState(BlockPos.containing(x, 9.0, z)).isAir
        val y = (player.y - 0.35).coerceAtLeast(if (isOverGround) 10.0 else Double.NEGATIVE_INFINITY)
        player.snapTo(x, y, z, player.yRot, player.xRot)
        if (isOverGround && y <= 10.05) {
            player.setOnGround(true)
            player.stopFallFlying()
        }
    }

    fun fireRocket(held: McItemStack): Boolean {
        if (!player.isFallFlying || held.item.toAgent() != Items.FIREWORK_ROCKET) return false
        held.shrink(1)
        rocketsFired++
        val (x, z) = server.ahead(16.0)
        player.snapTo(x, (player.y + 2.5).coerceAtMost(40.0), z, player.yRot, player.xRot)
        return true
    }

    private companion object {
        private val ARMOR_SLOTS =
            listOf(McEquipmentSlot.HEAD, McEquipmentSlot.CHEST, McEquipmentSlot.LEGS, McEquipmentSlot.FEET)
    }
}

/**
 * The x and z of the point [distance] blocks ahead of the player.
 *
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.ahead(distance: Double): Pair<Double, Double> {
    val yaw = Math.toRadians(mcPlayer.yRot.toDouble())
    return mcPlayer.x - sin(yaw) * distance to mcPlayer.z + cos(yaw) * distance
}
