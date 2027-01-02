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
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.fight.isAxe
import net.ccbluex.agent.skills.fight.isSword
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.skills.games.RoundSenses
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ServerExplosion
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RespawnAnchorBlock
import net.minecraft.world.level.block.state.BlockState
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import net.minecraft.world.entity.boss.enderdragon.EndCrystal as McEndCrystal
import net.minecraft.world.phys.AABB as McAABB

/** @agent claude-opus-5-6 */
internal class Arena(
    private val scenario: Scenario,
    seed: Long,
    val isNative: Boolean = NativeLibrary.isAvailable,
) {

    val world: TestWorld = scenario.ground.build()
    val level = TestLevel(world)
    val terrain = world.terrain()
    val floor = Ground.FLOOR
    val centre = Vec3(0.5, floor.toDouble(), 0.5)
    var tick = 0L
        private set

    val fighters: List<Fighter>
    private val random = Random(seed)
    private val flights = Flights(this)

    init {
        if (isNative) level.toAgent().copyAtOnce()
        val sides = List(scenario.ours) { scenario.us } + List(scenario.theirs) { scenario.them }
        fighters = sides.mapIndexed { index, side ->
            val ours = side === scenario.us
            val place = if (ours) index else index - scenario.ours
            val spread = (place - ((if (ours) scenario.ours else scenario.theirs) - 1) / 2.0) * 2.5
            val start = scenario.ground.start(ours, spread + (random.nextDouble() - 0.5) * 0.5)
            Fighter(this, side, scenario.kit, start, if (ours) -90f else 90f, random.nextLong())
        }
    }

    fun fight(): Bout {
        while (tick < MAX_TICKS && fighters.map(Fighter::side).distinct().all { alive(it) > 0 }) step()
        val (us, them) = fighters.map(Fighter::side).distinct()
        return Bout(
            won = alive(them) == 0 && alive(us) > 0,
            drawn = (alive(us) > 0) == (alive(them) > 0),
            ticks = tick.toInt(),
            ourHealth = health(us),
            theirHealth = health(them),
            ourVoidDeaths = fighters.count { it.side === us && it.diedInVoid },
            theirVoidDeaths = fighters.count { it.side === them && it.diedInVoid },
        )
    }

    private fun health(side: Side) = fighters.filter { it.side === side }
        .map { if (it.isAlive) it.handle.health.toDouble() else 0.0 }.average()

    private fun alive(side: Side) = fighters.count { it.side === side && it.isAlive }

    private fun step() {
        val order = if (tick % 2 == 0L) fighters else fighters.asReversed()
        for (fighter in order) if (fighter.isAlive) fighter.think()
        for (fighter in order) if (fighter.isAlive) fighter.move()
        pushApart()
        flights.tick()
        tick++
    }

    private fun pushApart() {
        for ((index, a) in fighters.withIndex()) for (b in fighters.drop(index + 1)) {
            if (!a.isAlive || !b.isAlive || !a.handle.boundingBox.intersects(b.handle.boundingBox)) continue
            val dx = b.handle.x - a.handle.x
            val dz = b.handle.z - a.handle.z
            val most = max(abs(dx), abs(dz))
            if (most < 0.01) continue
            val length = sqrt(most)
            val scale = min(1.0, 1.0 / length) / length * 0.05
            a.handle.deltaMovement = a.handle.deltaMovement.add(-dx * scale, 0.0, -dz * scale)
            b.handle.deltaMovement = b.handle.deltaMovement.add(dx * scale, 0.0, dz * scale)
        }
    }

    fun fighterOf(entity: Entity): Fighter? = fighters.firstOrNull { it.handle.id == entity.id }

    fun isFree(cell: BlockPos): Boolean {
        val box = McAABB(cell.toMinecraft())
        return world.getBlockState(cell).isAir && fighters.none { it.isAlive && it.handle.boundingBox.intersects(box) }
    }

    fun setBlock(pos: BlockPos, state: BlockState) {
        level.change(pos.toMinecraft(), state)
        terrain.invalidate(pos, state.toAgent())
        for (fighter in fighters) fighter.blockChanged(pos)
    }

    fun attack(attacker: Fighter, entity: Entity) {
        val crystal = entity.toMinecraft() as? McEndCrystal
        if (crystal != null) {
            crystal.discard()
            explode(entity.position(), 6.0, attacker)
            return
        }
        val target = fighterOf(entity)?.takeIf(Fighter::isAlive) ?: return
        val body = attacker.handle
        val modern = !attacker.isCombat1_8
        val charge = attacker.attackStrength
        val full = charge > 0.9f
        val falling = body.fallDistance > 0.0 && !body.onGround()
        val sprintHit = body.isSprinting && full
        val crit = full && falling && !(modern && body.isSprinting)
        val strength = (body.getEffect(MobEffects.STRENGTH)?.let { 3.0 * (it.amplifier + 1) } ?: 0.0)
        var damage = (attacker.attribute(Attributes.ATTACK_DAMAGE, 1.0) + strength) * (0.2 + charge * charge * 0.8)
        val weapon = attacker.player.mainHandItem
        val smash = body.mainHandItem.`is`(Items.MACE) && body.fallDistance > 1.5
        if (smash) damage += smashBonus(body.fallDistance)
        if (crit) damage *= 1.5
        val landed = hurt(target, damage, attacker)
        body.causeFoodExhaustion(0.1f)
        if (smash) {
            body.fallDistance = 0.0
            body.deltaMovement = body.deltaMovement.multiply(1.0, 0.0, 1.0)
            attacker.launched()
        }
        if (!landed) return
        if (sprintHit) {
            knock(target, 0.5, sin(radians(body.yRot)), -cos(radians(body.yRot)))
            body.deltaMovement = body.deltaMovement.multiply(0.6, 1.0, 0.6)
            body.isSprinting = false
        }
        val sweeps = modern && full && !crit && !sprintHit
        if (sweeps && body.onGround() && weapon.isSword) sweep(attacker, target, charge)
    }

    private fun smashBonus(fall: Double): Double = when {
        fall <= 3.0 -> 4.0 * fall
        fall <= 8.0 -> 12.0 + 2.0 * (fall - 3.0)
        else -> 22.0 + fall - 8.0
    }

    private fun sweep(attacker: Fighter, target: Fighter, charge: Float) {
        val body = attacker.handle
        val box = target.handle.boundingBox.inflate(1.0, 0.25, 1.0)
        for (other in fighters) {
            val swept = other !== target && other.side !== attacker.side && other.isAlive &&
                other.handle.boundingBox.intersects(box) && body.distanceToSqr(other.handle) < 9.0
            if (swept && hurt(other, charge.toDouble(), attacker)) {
                knock(other, 0.4, sin(radians(body.yRot)), -cos(radians(body.yRot)))
            }
        }
    }

    fun hurt(
        target: Fighter, amount: Double, attacker: Fighter?,
        from: Vec3? = attacker?.player?.position(), armored: Boolean = true,
    ): Boolean {
        val body = target.handle
        if (!target.isAlive || attacker != null && attacker !== target && attacker.side === target.side) return false
        if (from != null && target.isBlocking && facesPoint(target, from)) {
            attacker?.takeIf { it.player.mainHandItem.isAxe }?.let {
                body.cooldowns.addCooldown(body.useItem, 100)
                target.releaseUsingItem()
            }
            target.damaged(attacker)
            return false
        }
        val halved = if (target.halvesDamage) (1.0 + amount) * 0.5 else amount
        val dealt = when {
            body.damageCooldownTime <= 10 -> halved
            halved <= body.lastDamage -> return false
            else -> halved - body.lastDamage
        }
        val fresh = body.damageCooldownTime <= 10
        body.lastDamage = halved.toFloat()
        lose(target, if (armored) armor(target, dealt) else dealt)
        body.causeFoodExhaustion(0.1f)
        if (fresh) {
            body.damageCooldownTime = 20
            body.hurtDuration = 10
            body.hurtTime = 10
            if (from != null) knock(target, 0.4, from.x - body.x, from.z - body.z)
        }
        target.damaged(attacker)
        return true
    }

    private fun lose(target: Fighter, damage: Double) {
        if (scenario.kit.isHarmless) return
        val body = target.handle
        val soaked = min(body.absorptionAmount.toDouble(), damage)
        body.absorptionAmount -= soaked.toFloat()
        body.health -= (damage - soaked).toFloat()
        if (body.health > 0f) return
        val totem = listOf(body.mainHandItem, body.offhandItem).firstOrNull { it.`is`(Items.TOTEM_OF_UNDYING) }
        if (totem == null) {
            body.discard()
            return
        }
        totem.shrink(1)
        body.health = 1f
        body.removeAllEffects()
        body.addEffect(MobEffectInstance(MobEffects.REGENERATION, 900, 1))
        body.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 100, 1))
        body.absorptionAmount = 8f
    }

    private fun armor(target: Fighter, damage: Double): Double {
        val armor = worn(target, ARMOR)
        val kept = (armor - damage / (2.0 + worn(target, TOUGHNESS) / 4.0)).coerceIn(armor * 0.2, 20.0)
        return damage * (1.0 - kept / 25.0)
    }

    private fun worn(target: Fighter, attribute: Attribute): Double = ARMOR_SLOTS.sumOf { slot ->
        target.player.getItemBySlot(slot).computeAttribute(attribute, 0.0, slot)
    }

    private fun facesPoint(target: Fighter, point: Vec3): Boolean {
        val view = target.sentRotation.viewVector
        return view.x * (point.x - target.player.x) + view.z * (point.z - target.player.z) > 0.0
    }

    fun knock(target: Fighter, strength: Double, x: Double, z: Double) {
        val power = strength * (1.0 - worn(target, KNOCKBACK_RESISTANCE))
        val length = sqrt(x * x + z * z)
        if (length < 1.0E-5) return
        val body = target.handle
        val motion = body.deltaMovement
        val y = if (body.onGround() || target.isCombat1_8) min(0.4, motion.y / 2 + power) else motion.y
        body.setDeltaMovement(motion.x / 2 - x / length * power, y, motion.z / 2 - z / length * power)
    }

    fun explode(at: Vec3, radius: Double, source: Fighter) {
        for (target in fighters.filter(Fighter::isAlive)) {
            val body = target.handle
            val distance = target.player.position().distanceTo(at) / (radius * 2.0)
            if (distance > 1.0) continue
            val impact = (1.0 - distance) * ServerExplosion.getSeenPercent(at.toMinecraft(), body)
            val damage = (impact * impact + impact) / 2.0 * 7.0 * radius * 2.0 + 1.0
            if (target.side === source.side && target !== source) continue
            hurt(target, damage, source, from = at)
            push(target, at, impact)
        }
        level.getEntities(null, McAABB.ofSize(at.toMinecraft(), 12.0, 12.0, 12.0)) {
            it is McEndCrystal
        }.forEach { it.discard() }
    }

    fun push(target: Fighter, from: Vec3, power: Double) {
        val way = target.player.eyePosition.subtract(from)
        if (way.length() < 1.0E-4) return
        val push = way.normalize().scale(power)
        target.handle.deltaMovement = target.handle.deltaMovement.add(push.x, push.y, push.z)
    }

    fun useBlock(user: Fighter, stack: ItemStack, pos: BlockPos): Boolean {
        val state = world.getBlockState(pos).toMinecraft()
        if (!state.`is`(Blocks.RESPAWN_ANCHOR) || user.handle.isShiftKeyDown) return false
        val charge = state.getValue(RespawnAnchorBlock.CHARGE)
        if (stack.`is`(Items.GLOWSTONE) && charge < 4) {
            setBlock(pos, state.setValue(RespawnAnchorBlock.CHARGE, charge + 1))
            stack.shrink(1)
            return true
        }
        if (charge == 0) return false
        setBlock(pos, Blocks.AIR.defaultBlockState())
        explode(Vec3.atCenterOf(pos), 5.0, user)
        return true
    }

    fun placeCrystal(stack: ItemStack, hit: BlockHitResult): Boolean {
        val base = world.getBlockState(hit.blockPos).toMinecraft()
        val above = hit.blockPos.above()
        val fits = base.`is`(Blocks.OBSIDIAN) || base.`is`(Blocks.BEDROCK)
        if (!stack.`is`(Items.END_CRYSTAL) || !fits || !isFree(above)) return false
        level.add(McEndCrystal(level, above.x + 0.5, above.y.toDouble(), above.z + 0.5))
        stack.shrink(1)
        return true
    }

    fun shoot(shooter: Fighter, drawn: Int) = flights.shoot(shooter, drawn)

    fun throwItem(thrower: Fighter, stack: ItemStack): Boolean = flights.throwItem(thrower, stack)

    companion object {
        const val MAX_TICKS = 2400
        private val ARMOR = Attribute.of("armor")
        private val KNOCKBACK_RESISTANCE = Attribute.of("knockback_resistance")
        private val TOUGHNESS = Attribute.of("armor_toughness")
        private val ARMOR_SLOTS =
            listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

        fun radians(degrees: Float): Double = Math.toRadians(degrees.toDouble())
    }
}

/** @agent claude-opus-5-6 */
internal data class Bout(
    val won: Boolean,
    val drawn: Boolean,
    val ticks: Int,
    val ourHealth: Double,
    val theirHealth: Double,
    val ourVoidDeaths: Int,
    val theirVoidDeaths: Int,
)

/** @agent claude-opus-5-6 */
internal class Melee(private val arena: Arena, private val fighter: Fighter) : GameMode, RoundSenses {
    override val name = "Arena"
    override val phase = "Fighting"
    override val goal: String? = null
    override val senses: RoundSenses = this
    override val state = RoundState.PLAYING
    override val countdownSeconds: Int? = null
    override val matchSeconds: Int get() = (arena.tick / 20).toInt()
    override val isSpectator = false
    override val ownSpawn: Vec3? = null
    override fun tick(agent: Agent) = Unit
    override fun isOpponent(entity: Entity): Boolean =
        arena.fighterOf(entity)?.let { it.side !== fighter.side && it.isAlive } == true

    override fun isTeammate(entity: Entity): Boolean =
        arena.fighterOf(entity)?.let { it.side === fighter.side } == true
}
