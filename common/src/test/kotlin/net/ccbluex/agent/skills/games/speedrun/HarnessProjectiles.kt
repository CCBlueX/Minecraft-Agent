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

package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.projectile.EyeOfEnder
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * Steps Eyes of Ender and ballistic projectiles (arrows, snowballs, ender pearls) for [SpeedrunHarness].
 *
 * @agent gemini-4-neon
 */
internal class HarnessProjectiles(
    private val harness: SpeedrunHarness,
    private val onBlazeHit: (Blaze, Float) -> Unit,
) {
    var enderPearlsLanded: Int = 0
        private set

    private val activeEyes = ArrayList<ActiveEye>()
    private val activeProjectiles = ArrayList<ActiveProjectile>()

    fun spawnEnderEye(stack: ItemStack): Boolean {
        val player = harness.mcPlayer
        val eye = EyeOfEnder(harness.mcLevel, player.x, player.getY(0.5), player.z)
        eye.setItem(stack.copy())
        eye.signalTo(harness.strongholdTarget)
        harness.mcLevel.add(eye)
        activeEyes += ActiveEye(eye)
        stack.shrink(1)
        return true
    }

    fun launch(
        stack: ItemStack,
        speed: Double,
        gravity: Double,
        damage: Float,
        isPearl: Boolean = false,
    ): Boolean {
        stack.shrink(1)
        activeProjectiles += ActiveProjectile(
            pos = harness.body.player.eyePosition.subtract(0.0, 0.1, 0.0),
            vel = harness.body.sentRotation.viewVector.scale(speed),
            gravity = gravity,
            damage = damage,
            isPearl = isPearl,
        )
        return true
    }

    fun stepAll() {
        stepEyes()
        stepProjectiles()
    }

    private fun stepEyes() {
        val iter = activeEyes.iterator()
        while (iter.hasNext()) {
            val active = iter.next()
            active.eye.tick()
            active.life++
            if (active.life > 80 || !active.eye.isAlive) {
                val pos = active.eye.position()
                active.eye.discard()
                harness.mcLevel.add(ItemEntity(harness.mcLevel, pos.x, pos.y, pos.z, ItemStack(Items.ENDER_EYE, 1)))
                iter.remove()
            }
        }
    }

    private fun stepProjectiles() {
        val iter = activeProjectiles.iterator()
        while (iter.hasNext()) {
            val proj = iter.next()
            val next = proj.pos.add(proj.vel)
            if (checkHit(proj, next) || ++proj.ticks > 120) {
                iter.remove()
                continue
            }
            proj.pos = next
            proj.vel = Vec3(proj.vel.x * 0.99, proj.vel.y * 0.99 - proj.gravity, proj.vel.z * 0.99)
        }
    }

    private fun checkHit(proj: ActiveProjectile, next: Vec3): Boolean {
        val blockHit = harness.levelView.clip(ClipContext(proj.pos, next, ClipContext.Block.COLLIDER, null))
        val end = if (blockHit.type != HitResult.Type.MISS) blockHit.location else next
        val segment = AABB(
            minOf(proj.pos.x, end.x) - 1.2,
            minOf(proj.pos.y, end.y) - 1.2,
            minOf(proj.pos.z, end.z) - 1.2,
            maxOf(proj.pos.x, end.x) + 1.2,
            maxOf(proj.pos.y, end.y) + 1.2,
            maxOf(proj.pos.z, end.z) + 1.2,
        )
        if (hitEntityInSegment(proj, end, segment)) return true
        if (blockHit.type == HitResult.Type.MISS) return false
        if (proj.isPearl) {
            val land = blockHit.blockPos.relative(blockHit.direction)
            harness.teleportPlayerSafe(land.x + 0.5, land.y.toDouble(), land.z + 0.5)
            enderPearlsLanded++
        }
        return true
    }

    private fun hitEntityInSegment(proj: ActiveProjectile, next: Vec3, segment: AABB): Boolean {
        val crystals = harness.mcLevel.getEntities(harness.mcPlayer, segment.toMinecraft()) {
            it is EndCrystal && it.isAlive
        }
        for (entity in crystals) {
            if (entity.boundingBox.toAgent().inflate(0.3).clip(proj.pos, next) != null) {
                entity.discard()
                return true
            }
        }
        val blazes = harness.mcLevel.getEntities(harness.mcPlayer, segment.toMinecraft()) {
            it is Blaze && it.isAlive
        }
        for (entity in blazes) {
            if (entity.boundingBox.toAgent().inflate(0.5).clip(proj.pos, next) != null) {
                onBlazeHit(entity as Blaze, proj.damage)
                return true
            }
        }
        return false
    }

    private class ActiveEye(val eye: EyeOfEnder, var life: Int = 0)
    private class ActiveProjectile(
        var pos: Vec3,
        var vel: Vec3,
        val gravity: Double,
        val damage: Float,
        val isPearl: Boolean = false,
        var ticks: Int = 0,
    )
}
