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

package net.ccbluex.agent.skills.dragon

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val BOW_SPEED = 3.0
private const val BOW_GRAVITY = 0.05
private const val BOW_DRAW_TICKS = 20
private const val THROW_SPEED = 1.5
private const val THROW_GRAVITY = 0.03
private const val PROJECTILE_DRAG = 0.99
private const val MAX_SIM_TICKS = 140
private const val CRYSTAL_HIT_MARGIN = 1.1

/**
 * One end crystal on an obsidian pillar, classified by whether iron bars surround it.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class CrystalTarget(
    public val crystal: EndCrystal,
    public val isCaged: Boolean,
    public val distance: Double,
)

/**
 * End crystal scanning and ballistic trajectory solver for shooting crystals off obsidian pillars.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object EndCrystals {

    /**
     * Whether iron bars enclose [crystal] on its pillar top.
     */
    @JvmStatic
    public fun isCaged(level: BlockGetter, crystal: EndCrystal): Boolean {
        val pos = crystal.blockPosition()
        return BlockPos.betweenClosed(pos.offset(-2, -1, -2), pos.offset(2, 2, 2))
            .any { level.getBlockState(it).`is`(Blocks.IRON_BARS) }
    }

    /**
     * All alive end crystals within [radius] of [origin], uncaged first and nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun scan(level: Level, origin: Vec3, radius: Double = 96.0): List<CrystalTarget> {
        val box = AABB(origin.x - radius, -64.0, origin.z - radius, origin.x + radius, 256.0, origin.z + radius)
        return level.getEntitiesOfClass(EndCrystal::class.java, box) { it.isAlive && !it.isRemoved }
            .map { crystal -> CrystalTarget(crystal, isCaged(level, crystal), crystal.position().distanceTo(origin)) }
            .sortedWith(compareBy<CrystalTarget> { it.isCaged }.thenBy { it.distance })
    }

    /**
     * Computes the view rotation for a projectile launched from [eye] with [speed], [gravity] and [drag] to hit
     * [target] without striking a solid block in [level]; null when unreachable or blocked.
     */
    @JvmStatic
    @JvmOverloads
    public fun ballisticRotation(
        level: BlockGetter,
        eye: Vec3,
        target: Vec3,
        speed: Double,
        gravity: Double,
        drag: Double = PROJECTILE_DRAG,
    ): ViewRotation? {
        val yRot = ViewRotation.fromVector(target.subtract(eye)).yRot
        val targetBox = AABB(
            target.x - CRYSTAL_HIT_MARGIN,
            target.y - CRYSTAL_HIT_MARGIN,
            target.z - CRYSTAL_HIT_MARGIN,
            target.x + CRYSTAL_HIT_MARGIN,
            target.y + CRYSTAL_HIT_MARGIN,
            target.z + CRYSTAL_HIT_MARGIN,
        )
        val physics = ProjectilePhysics(speed, gravity, drag)
        var best: ViewRotation? = null
        var bestTicks = Int.MAX_VALUE
        for (pitchSteps in -170..90) {
            val xRot = pitchSteps * 0.5f
            val rotation = ViewRotation(yRot, xRot)
            val hitTick = simulateHit(level, eye, rotation, physics, targetBox, target.y - 4.0)
            if (hitTick != null && hitTick < bestTicks) {
                bestTicks = hitTick
                best = rotation
            }
        }
        return best
    }

    private data class ProjectilePhysics(val speed: Double, val gravity: Double, val drag: Double)

    private fun simulateHit(
        level: BlockGetter,
        eye: Vec3,
        rotation: ViewRotation,
        physics: ProjectilePhysics,
        targetBox: AABB,
        floorY: Double,
    ): Int? {
        var pos = eye
        var vel = rotation.viewVector.scale(physics.speed)
        for (tick in 1..MAX_SIM_TICKS) {
            val next = pos.add(vel)
            if (targetBox.clip(pos, next) != null) return tick
            val hit = level.clip(ClipContext(pos, next, ClipContext.Block.COLLIDER, null))
            if (hit.type != HitResult.Type.MISS) return null
            pos = next
            vel = Vec3(vel.x * physics.drag, vel.y * physics.drag - physics.gravity, vel.z * physics.drag)
            if (vel.y < 0.0 && pos.y < floorY) return null
        }
        return null
    }
}

/**
 * Destroys end crystals within [radius] using bow shots or snowballs/eggs for uncaged crystals with ballistic lead,
 * and breaking iron bars / striking directly when in reach; returns the number of crystals destroyed.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.destroyEndCrystals(radius: Double = 96.0): Int {
    var destroyed = 0
    val targets = EndCrystals.scan(body.level, body.player.position(), radius)
    for (target in targets) {
        if (!body.player.isAlive) break
        if (!target.crystal.isAlive || target.crystal.isRemoved) continue
        if (destroyCrystal(target)) destroyed++
    }
    return destroyed
}

private suspend fun Agent.destroyCrystal(target: CrystalTarget): Boolean {
    val crystal = target.crystal
    if (!target.isCaged && shootCrystal(crystal)) return true
    if (target.isCaged) openCageBar(crystal)
    if (body.player.distanceTo(crystal) <= body.maxAttackReach) {
        return strikeCrystal(crystal)
    }
    if (goTo(crystal.position(), 3.5) == Ending.ARRIVED) {
        if (EndCrystals.isCaged(body.level, crystal)) openCageBar(crystal)
        return strikeCrystal(crystal)
    }
    return shootCrystal(crystal)
}

private suspend fun Agent.shootCrystal(crystal: EndCrystal): Boolean {
    val bowSlot = loadedBowSlot()
    if (bowSlot != null && shootWithBow(bowSlot, crystal)) return true
    val throwSlot = throwableSlot()
    if (throwSlot != null && throwAtCrystal(throwSlot, crystal)) return true
    return !crystal.isAlive || crystal.isRemoved
}

private suspend fun Agent.shootWithBow(bowSlot: Int, crystal: EndCrystal): Boolean {
    val target = crystal.boundingBox.center
    val rotation = EndCrystals.ballisticRotation(body.level, body.player.eyePosition, target, BOW_SPEED, BOW_GRAVITY)
        ?: return false
    try {
        val hotbar = hold(bowSlot)
        if (!aimRotation(rotation, hotbar)) return false
        body.selectHotbarSlot(hotbar)
        body.startUsingItem(InteractionHand.MAIN_HAND)
        tickConditional(BOW_DRAW_TICKS) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(rotation, LookPurpose.AIM)
            !body.player.isAlive || !crystal.isAlive
        }
        body.releaseUsingItem()
        tickConditional(45) { !crystal.isAlive || crystal.isRemoved || !body.player.isAlive }
    } finally {
        if (body.isUsingItem) body.releaseUsingItem()
        body.releaseHotbarSlot()
    }
    return !crystal.isAlive || crystal.isRemoved
}

private suspend fun Agent.throwAtCrystal(slot: Int, crystal: EndCrystal): Boolean {
    val target = crystal.boundingBox.center
    val rotation = EndCrystals.ballisticRotation(
        body.level,
        body.player.eyePosition,
        target,
        THROW_SPEED,
        THROW_GRAVITY,
    ) ?: return false
    try {
        val hotbar = hold(slot)
        if (!aimRotation(rotation, hotbar)) return false
        body.selectHotbarSlot(hotbar)
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
        tickConditional(45) { !crystal.isAlive || crystal.isRemoved || !body.player.isAlive }
    } finally {
        body.releaseHotbarSlot()
    }
    return !crystal.isAlive || crystal.isRemoved
}

private suspend fun Agent.openCageBar(crystal: EndCrystal) {
    val pos = crystal.blockPosition()
    val bar = BlockPos.betweenClosed(pos.offset(-2, 0, -2), pos.offset(2, 1, 2))
        .map(BlockPos::immutable)
        .filter { body.level.getBlockState(it).`is`(Blocks.IRON_BARS) }
        .minByOrNull { it.distSqr(body.player.blockPosition()) } ?: return
    dig(bar, forDrops = false)
}

private suspend fun Agent.strikeCrystal(crystal: EndCrystal): Boolean {
    val aim = ViewRotation.fromVector(crystal.boundingBox.center.subtract(body.player.eyePosition))
    aimRotation(aim, -1)
    if (body.player.distanceTo(crystal) <= body.maxAttackReach && navigator.canHit(crystal)) {
        body.attack(crystal)
        waitTicks(2)
    }
    return !crystal.isAlive || crystal.isRemoved
}

private suspend fun Agent.aimRotation(rotation: ViewRotation, hotbar: Int): Boolean {
    val timedOut = tickConditional(15) {
        takeMovement()
        if (hotbar >= 0) body.selectHotbarSlot(hotbar)
        body.look(rotation, LookPurpose.AIM)
        abs(Mth.wrapDegrees(body.sentRotation.yRot - rotation.yRot)) < 2.5f &&
            abs(body.sentRotation.xRot - rotation.xRot) < 2.5f
    }
    return !timedOut
}

private fun Agent.loadedBowSlot(): Int? {
    val inventory = body.player.inventory
    val bow = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(Items.BOW) } ?: return null
    val infinite = inventory.getItem(bow).getEnchantmentLevel(Enchantments.INFINITY) > 0
    return bow.takeIf { infinite || inventory.countItem(Items.ARROW) > 0 }
}

private fun Agent.throwableSlot(): Int? {
    val inventory = body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
        val stack = inventory.getItem(slot)
        stack.`is`(Items.SNOWBALL) || stack.`is`(Items.EGG) || stack.`is`(Items.BLUE_EGG) ||
            stack.`is`(Items.BROWN_EGG)
    }
}
