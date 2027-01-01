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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.block.BlockKind as AgentBlockKind
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinBrute
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Simulates mobs, bartering, fireballs, combat, and Ender Dragon bed blasts for [SpeedrunHarness].
 *
 * @agent gemini-4-neon
 */
internal class HarnessEntities(private val harness: SpeedrunHarness) {
    var bedsDetonatedDuringIFrames: Int = 0
        private set
    var blastShieldProtectedBlasts: Int = 0
        private set
    var golemHitsTaken: Int = 0
        private set
    var fireballsDeflected: Int = 0
        private set
    var fireballHitsTaken: Int = 0
        private set
    var crystalShieldBlocks: Int = 0
        private set
    var bastionAggroTriggers: Int = 0
        private set

    private val projectiles = HarnessProjectiles(harness, ::damageBlaze)
    val enderPearlsLanded: Int get() = projectiles.enderPearlsLanded

    private val activePiglins = ArrayList<ActivePiglin>()
    private val activeBrutes = ArrayList<PiglinBrute>()
    private val playerDroppedIds = HashMap<Int, Int>()
    private val activeBlazes = ArrayList<ActiveBlaze>()
    private val activeGolems = ArrayList<ActiveGolem>()
    private val activeFireballs = ArrayList<ActiveFireball>()
    private val activeSilverfish = ArrayList<Silverfish>()
    private var activeDragon: ActiveDragon? = null
    private var zeroCycleDragon: ZeroCycleDragon? = null
    private var portalBedFountain: BlockPos? = null

    fun registerIronGolem(golem: IronGolem, ironDrops: Int = 4) {
        harness.mcLevel.add(golem)
        activeGolems += ActiveGolem(golem, ironDrops)
    }

    fun registerFireball(fireball: LargeFireball, velocity: Vec3) {
        fireball.setDeltaMovement(velocity.x, velocity.y, velocity.z)
        harness.mcLevel.add(fireball)
        activeFireballs += ActiveFireball(fireball, velocity)
    }

    fun registerSilverfish(fish: Silverfish) {
        harness.mcLevel.add(fish)
        activeSilverfish += fish
    }

    fun registerPiglin(piglin: Piglin, dropItem: Item = Items.ENDER_PEARL, dropCount: Int = 4) {
        harness.mcLevel.add(piglin)
        activePiglins += ActivePiglin(piglin, dropItem, dropCount)
    }

    fun registerPiglinBrute(brute: PiglinBrute) {
        harness.mcLevel.add(brute)
        activeBrutes += brute
    }

    fun registerBlaze(blaze: Blaze, rodsOnDeath: Int = 1) {
        harness.mcLevel.add(blaze)
        activeBlazes += ActiveBlaze(blaze, rodsOnDeath)
    }

    fun registerDragon(dragon: EnderDragon, fountainCenter: BlockPos) {
        harness.mcLevel.add(dragon)
        portalBedFountain = fountainCenter
        dragon.setFightOrigin(fountainCenter.toMinecraft())
        activeDragon = ActiveDragon(dragon, fountainCenter)
        zeroCycleDragon = null
    }

    fun registerZeroCycleDragon(dragon: EnderDragon, pillarTop: BlockPos) {
        harness.mcLevel.add(dragon)
        activeDragon = ActiveDragon(dragon, pillarTop)
        zeroCycleDragon = ZeroCycleDragon(dragon, pillarTop)
    }

    fun spawnDroppedItem(stack: ItemStack, eye: Vec3, look: Vec3) {
        val raw = eye.add(look.scale(1.15))
        var landingY = raw.y
        val bx = floor(raw.x).toInt()
        val bz = floor(raw.z).toInt()
        var by = floor(landingY).toInt()
        while (by > -60 && harness.world.getBlockState(BlockPos(bx, by - 1, bz)).canBeReplaced()) {
            by--
            landingY = by.toDouble()
        }
        val entity = ItemEntity(harness.mcLevel, raw.x, landingY + 0.15, raw.z, stack)
        harness.mcLevel.add(entity)
        playerDroppedIds[entity.id] = harness.totalTicks + 40
    }

    fun onBastionRiskAction() {
        val eye = harness.body.player.eyePosition
        val watchers = activePiglins.map { it.piglin }.filter { it.isAlive } + activeBrutes.filter { it.isAlive }
        for (mob in watchers) {
            if (mob.distanceTo(harness.mcPlayer) > 16.0) continue
            val mobEye = Vec3(mob.x, mob.eyeY, mob.z)
            val clip = ClipContext(mobEye, eye, ClipContext.Block.COLLIDER, null)
            if (harness.levelView.clip(clip).type == HitResult.Type.MISS) {
                bastionAggroTriggers++
            }
        }
    }

    fun spawnEnderEye(stack: ItemStack): Boolean = projectiles.spawnEnderEye(stack)

    fun launchProjectile(
        stack: ItemStack,
        speed: Double,
        gravity: Double,
        damage: Float,
        isPearl: Boolean = false,
    ): Boolean = projectiles.launch(
        stack = stack,
        speed = speed,
        gravity = gravity,
        damage = damage,
        isPearl = isPearl,
    )

    fun stepAll() {
        stepItemPickups()
        projectiles.stepAll()
        stepPiglins()
        stepBlazes()
        stepGolems()
        stepFireballs()
        stepDragon()
    }

    fun interact(entity: Entity): Boolean {
        val piglinState = activePiglins.firstOrNull { it.piglin.id == entity.id } ?: return false
        if (!harness.mcPlayer.mainHandItem.`is`(Items.GOLD_INGOT) || piglinState.admireTicks > 0) return false
        harness.mcPlayer.mainHandItem.shrink(1)
        piglinState.piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.GOLD_INGOT, 1))
        piglinState.admireTicks = 119
        return true
    }

    fun attack(target: Entity) {
        when (val mc = target.toMinecraft()) {
            is EndCrystal -> attackCrystal(mc)
            is Blaze -> damageBlaze(mc, 7f)
            is IronGolem -> attackGolem(mc)
            is Silverfish -> attackSilverfish(mc)
            is LargeFireball -> deflectFireball(mc)
            is EnderDragon -> attackDragon(mc)
        }
    }

    fun handleBedExplosion(bedPos: BlockPos) {
        val world = harness.world
        world.set(bedPos.x, bedPos.y, bedPos.z, Blocks.AIR.defaultBlockState())
        for (dir in Direction.Plane.HORIZONTAL) {
            val adj = bedPos.relative(dir)
            if (world.getBlockState(adj).`is`(AgentBlockKind.BED)) {
                world.set(adj.x, adj.y, adj.z, Blocks.AIR.defaultBlockState())
            }
        }
        val mid = Vec3.atCenterOf(bedPos).add(harness.mcPlayer.position().toAgent()).scale(0.5)
        if (!world.getBlockState(BlockPos.containing(mid)).isAir) blastShieldProtectedBlasts++
        val state = activeDragon ?: return
        val dragon = state.dragon
        if (!dragon.isAlive) return
        if (dragon.hurtTime > 0) {
            bedsDetonatedDuringIFrames++
            return
        }
        val headDist = dragon.head.position().toAgent().distanceTo(Vec3.atCenterOf(bedPos))
        if (headDist <= 5.5) {
            dragon.health = (dragon.health - 45f).coerceAtLeast(0f)
            dragon.hurtTime = 10
            if (dragon.health <= 0f) {
                dragon.phaseManager.setPhase(EnderDragonPhase.DYING)
                dragon.discard()
                openEndReturnPortal(state.fountainCenter)
            }
        }
    }

    private fun attackCrystal(crystal: EndCrystal) {
        val feet = harness.mcPlayer.blockPosition().toAgent()
        val hasShield = Direction.Plane.HORIZONTAL.any { dir ->
            !harness.world.getBlockState(feet.relative(dir)).canBeReplaced()
        }
        if (hasShield) crystalShieldBlocks++
        crystal.discard()
    }

    private fun attackGolem(golem: IronGolem) {
        val state = activeGolems.firstOrNull { it.golem === golem }
        state?.aggroed = true
        golem.health = (golem.health - 9f).coerceAtLeast(0f)
        if (golem.health <= 0f) {
            val p = golem.position()
            golem.discard()
            val drops = state?.ironDrops ?: 4
            harness.mcLevel.add(ItemEntity(harness.mcLevel, p.x, p.y + 0.5, p.z, ItemStack(Items.IRON_INGOT, drops)))
        }
    }

    private fun attackSilverfish(fish: Silverfish) {
        fish.health = (fish.health - 8f).coerceAtLeast(0f)
        if (fish.health <= 0f) fish.discard()
    }

    private fun deflectFireball(fireball: LargeFireball) {
        val state = activeFireballs.firstOrNull { it.fireball === fireball } ?: return
        state.velocity = state.velocity.scale(-1.2)
        state.deflected = true
        fireballsDeflected++
    }

    private fun attackDragon(dragon: EnderDragon) {
        if (dragon.hurtTime != 0) return
        dragon.health = (dragon.health - 9f).coerceAtLeast(0f)
        dragon.hurtTime = 10
        if (dragon.health <= 0f) {
            dragon.phaseManager.setPhase(EnderDragonPhase.DYING)
            dragon.discard()
            portalBedFountain?.let(::openEndReturnPortal)
        }
    }

    private fun stepItemPickups() {
        val player = harness.mcPlayer
        val box = player.boundingBox.inflate(1.8, 1.2, 1.8)
        val items = harness.mcLevel.getEntities(player, box) { it is ItemEntity && it.isAlive }
        for (entity in items) {
            val drop = entity as ItemEntity
            val delayUntil = playerDroppedIds[drop.id]
            if (delayUntil != null && harness.totalTicks < delayUntil) continue
            player.inventory.add(drop.item.copy())
            drop.discard()
            playerDroppedIds.remove(drop.id)
        }
    }

    private fun stepGolems() {
        val player = harness.mcPlayer
        for (state in activeGolems) {
            val golem = state.golem
            if (!golem.isAlive || !state.aggroed) continue
            val dx = player.x - golem.x
            val dz = player.z - golem.z
            val hDist = hypot(dx, dz)
            if (hDist > 1.2) {
                val step = 0.22 / hDist
                golem.setPos(golem.x + dx * step, golem.y, golem.z + dz * step)
            }
            if (hDist <= 2.4 && player.y - golem.y < 2.6 && ++state.attackCooldown >= 20) {
                state.attackCooldown = 0
                golemHitsTaken++
                player.health = (player.health - 7.5f).coerceAtLeast(1f)
            }
        }
    }

    private fun stepFireballs() {
        val iter = activeFireballs.iterator()
        while (iter.hasNext()) {
            val state = iter.next()
            val fb = state.fireball
            if (!fb.isAlive) {
                iter.remove()
                continue
            }
            fb.setPos(fb.x + state.velocity.x, fb.y + state.velocity.y, fb.z + state.velocity.z)
            fb.setDeltaMovement(state.velocity.x, state.velocity.y, state.velocity.z)
            if (!state.deflected && fb.distanceTo(harness.mcPlayer) <= 1.5f) {
                fireballHitsTaken++
                fb.discard()
                iter.remove()
            } else if (++state.ticks > 120) {
                fb.discard()
                iter.remove()
            }
        }
    }

    private fun stepPiglins() {
        val goldDrops = harness.mcLevel.getEntities(
            harness.mcPlayer,
            harness.mcPlayer.boundingBox.inflate(18.0),
        ) { it is ItemEntity && it.isAlive && it.item.`is`(Items.GOLD_INGOT) }.map { it as ItemEntity }
        for (state in activePiglins) {
            val piglin = state.piglin
            if (!piglin.isAlive) continue
            if (state.admireTicks > 0) {
                state.admireTicks--
                if (state.admireTicks == 0) finishPiglinBarter(state)
                continue
            }
            stepIdlePiglinGold(state, goldDrops)
        }
    }

    private fun finishPiglinBarter(state: ActivePiglin) {
        val piglin = state.piglin
        piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY)
        val player = harness.mcPlayer
        val drop = ItemStack(state.dropItem, state.dropCount)
        if (piglin.distanceTo(player) <= 4.5f) {
            harness.mcLevel.add(ItemEntity(harness.mcLevel, player.x, player.y + 0.5, player.z, drop))
        } else {
            val p = piglin.position()
            harness.mcLevel.add(ItemEntity(harness.mcLevel, p.x, p.y + 0.5, p.z, drop))
        }
    }

    private fun stepIdlePiglinGold(state: ActivePiglin, goldDrops: List<ItemEntity>) {
        val piglin = state.piglin
        val target = goldDrops.firstOrNull { it.isAlive && !it.item.isEmpty && piglin.distanceTo(it) <= 9.0f }
            ?: return
        val dx = target.x - piglin.x
        val dz = target.z - piglin.z
        val hDist = hypot(dx, dz)
        if (hDist <= 1.0 && abs(target.y - piglin.y) <= 1.1) {
            target.item.shrink(1)
            if (target.item.isEmpty) target.discard()
            piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.GOLD_INGOT, 1))
            state.admireTicks = 119
            return
        }
        val step = (0.28 / hDist.coerceAtLeast(0.01)).coerceAtMost(1.0)
        val nx = piglin.x + dx * step
        val nz = piglin.z + dz * step
        var ny = piglin.y
        val bx = floor(nx).toInt()
        val bz = floor(nz).toInt()
        var by = floor(ny).toInt()
        while (by > -60 && harness.world.getBlockState(BlockPos(bx, by - 1, bz)).canBeReplaced()) {
            by--
            ny = by.toDouble()
        }
        piglin.setPos(nx, ny, nz)
    }

    private fun stepBlazes() {
        for (state in activeBlazes) {
            if (!state.blaze.isAlive) continue
            state.phaseTick++
            setBlazeCharged(state.blaze, state.phaseTick % 40 in 15..25)
        }
    }

    private fun stepDragon() {
        zeroCycleDragon?.let { zc ->
            val dragon = zc.dragon
            if (!dragon.isAlive) return
            if (dragon.hurtTime > 0) dragon.hurtTime--
            zc.phaseTick++
            val angle = zc.phaseTick * 0.08
            val rx = cos(angle) * 4.5
            val rz = sin(angle) * 3.5
            val cx = zc.pillarTop.x + 0.5 + rx
            val cy = zc.pillarTop.y + 2.5
            val cz = zc.pillarTop.z + 0.5 + rz
            val vx = -sin(angle) * 4.5 * 0.08
            val vz = cos(angle) * 3.5 * 0.08
            dragon.setPos(cx, cy + 1.5, cz)
            dragon.setDeltaMovement(vx, 0.0, vz)
            dragon.head.setPos(cx, cy, cz)
            return
        }
        val state = activeDragon ?: return
        val dragon = state.dragon
        if (!dragon.isAlive) return
        if (dragon.hurtTime > 0) dragon.hurtTime--
        state.phaseTick++
        if (state.phaseTick == 15) {
            dragon.phaseManager.setPhase(EnderDragonPhase.SITTING_FLAMING)
            val perch = state.fountainCenter
            dragon.setPos(perch.x + 0.5, perch.y + 4.0, perch.z + 0.5)
            dragon.head.setPos(perch.x + 0.5, perch.y + 2.5, perch.z + 1.5)
        }
    }

    private fun damageBlaze(blaze: Blaze, amount: Float) {
        blaze.health = (blaze.health - amount).coerceAtLeast(0f)
        if (blaze.health <= 0f) {
            val state = activeBlazes.firstOrNull { it.blaze === blaze }
            val p = blaze.position()
            blaze.discard()
            val rods = state?.rodsOnDeath ?: 1
            if (rods > 0) {
                harness.mcLevel.add(ItemEntity(harness.mcLevel, p.x, p.y + 0.5, p.z, ItemStack(Items.BLAZE_ROD, rods)))
            }
        }
    }

    private fun openEndReturnPortal(center: BlockPos) {
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (dx == 0 && dz == 0) continue
                if (abs(dx) == 2 && abs(dz) == 2) continue
                harness.world.set(center.x + dx, center.y, center.z + dz, Blocks.END_PORTAL.defaultBlockState())
            }
        }
    }

    private fun setBlazeCharged(blaze: Blaze, charged: Boolean) {
        val method = Blaze::class.java.getDeclaredMethod("setCharged", Boolean::class.javaPrimitiveType)
        method.isAccessible = true
        method.invoke(blaze, charged)
    }

    private class ActivePiglin(val piglin: Piglin, val dropItem: Item, val dropCount: Int, var admireTicks: Int = 0)
    private class ActiveBlaze(val blaze: Blaze, val rodsOnDeath: Int, var phaseTick: Int = 0)
    private class ActiveGolem(
        val golem: IronGolem,
        val ironDrops: Int,
        var attackCooldown: Int = 0,
        var aggroed: Boolean = false,
    )
    private class ActiveFireball(
        val fireball: LargeFireball,
        var velocity: Vec3,
        var deflected: Boolean = false,
        var ticks: Int = 0,
    )
    private class ActiveDragon(val dragon: EnderDragon, val fountainCenter: BlockPos, var phaseTick: Int = 0)
    private class ZeroCycleDragon(val dragon: EnderDragon, val pillarTop: BlockPos, var phaseTick: Int = 0)
}
