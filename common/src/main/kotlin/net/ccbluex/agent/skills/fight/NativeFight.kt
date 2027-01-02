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
package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.natives.NativeActions
import net.ccbluex.agent.natives.NativeCandidate
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.natives.NativeFighter
import net.ccbluex.agent.natives.NativeLevel
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativeMover
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeSenses
import net.ccbluex.agent.natives.NativeSnapshot
import net.ccbluex.agent.natives.NativeStep
import net.ccbluex.agent.natives.NativeUse
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.simulation.SimulationHooks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.Projectile
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.concurrent.CompletableFuture.runAsync
import kotlin.math.max

/**
 * A fight the library plays. [kotlin] plays the ticks it cannot: without the library or a copy of the level's blocks,
 * under a changed movement, and with a kit whose skills only Kotlin has.
 *
 * @agent claude-opus-5-6
 */
internal class NativeFight(private val kotlin: BuiltInFight) : RuledFight, NativeActions {
    private val body get() = kotlin.body
    private val player get() = body.player
    override val rules: Rules get() = kotlin.rules
    private val lists = HostScores(kotlin.tactics)

    private var engaged: LivingEntity? = null
    private var registry: NativeRegistry? = null
    private var fighter: NativeFighter? = null
    private var isFighting = false
    private var isHurt = false
    private var hurtAt = Long.MIN_VALUE / 2
    private var attacker: LivingEntity? = null
    private var needsKotlin = false
    private var hasFailed = false
    private var isPreparing = false
    private var ticks = 0L
    private var held: Int? = null
    private var landing: Landing? = null
    private val near = HashMap<Int, Entity>()
    private val opponents = HashSet<Int>()
    private var situation: Situation? = null
    private var explained = ""
    private var explainAt = 0L

    /**
     * The agent of the running tick.
     */
    private var agent: Agent? = null

    override val target: LivingEntity?
        get() = if (isFighting) fighter?.target?.let(near::get) as? LivingEntity else kotlin.target
    override val isHealing: Boolean get() = if (isFighting) fighter?.isHealing == true else kotlin.isHealing
    override val isBusy: Boolean get() = if (isFighting) fighter?.isBusy == true else kotlin.isBusy
    override val stats: Stats get() = kotlin.stats

    override fun engage(target: LivingEntity) {
        engaged = target
        kotlin.engage(target)
    }

    override fun disengage() {
        engaged = null
        kotlin.disengage()
        rest()
    }

    override fun damaged(agent: Agent, attacker: Entity?) {
        kotlin.damaged(agent, attacker)
        this.attacker = kotlin.enemyBehind(agent, attacker)
        isHurt = true
        hurtAt = ticks
    }

    override fun tick(agent: Agent) {
        ticks++
        engaged = engaged?.takeIf(kotlin::valid)
        val blocks = if (canFight()) blocks(agent) else null
        if (blocks == null) return leaveToKotlin(agent)
        this.agent = agent
        try {
            fight(agent, blocks)
        } catch (e: NativeException) {
            agent.logger.warn("The native library stopped fighting", e)
            hasFailed = true
            leaveToKotlin(agent)
        } finally {
            this.agent = null
            forgetHit()
        }
    }

    private fun forgetHit() {
        isHurt = false
        attacker = null
    }

    private fun leaveToKotlin(agent: Agent) {
        rest()
        engaged?.let(kotlin::engage)
        kotlin.tick(agent)
        forgetHit()
    }

    /**
     * The blocks the library fights on. Without a route search before it, the first call has their registry made.
     */
    private fun blocks(agent: Agent): LiveBlocks? {
        val level = body.level as? NativeLevel ?: return null
        level.liveBlocks?.let { return it }
        if (isPreparing) return null
        isPreparing = true
        val at = player.blockPosition()
        val snapshot = body.level.snapshot(at.x, at.y, at.z, at.x, at.y, at.z) as? NativeSnapshot ?: return null
        runAsync { snapshot.registry }.exceptionally { failure ->
            agent.logger.warn("The native library cannot fight on these blocks", failure)
            null
        }
        return null
    }

    private fun canFight(): Boolean {
        if (hasFailed || !NativeLibrary.isAvailable || body.player !is NativeMover) return false
        if (ticks % KIT_TICKS == 1L) needsKotlin = hasKotlinKit()
        val area = rules.area
        return !needsKotlin && body.simulationHooks === SimulationHooks.VANILLA &&
            (area == null || area is BoxArea || area is SphereArea)
    }

    /**
     * Whether it carries what [SpearCharge], [Rocket] or [CartBomb] need.
     */
    private fun hasKotlinKit(): Boolean {
        val stacks = (0..Inventory.SLOT_OFFHAND).map(player.inventory::getItem)
        fun has(matches: (ItemStack) -> Boolean) = stacks.any(matches)
        return has { it.isSpear } || has { it.isOf(Items.TNT_MINECART) } && Skill.CART_BOMB in rules.skills ||
            has { it.canGlideUsing(EquipmentSlot.CHEST) } && has { it.isOf(Items.FIREWORK_ROCKET) } &&
            Skill.ROCKET in rules.skills
    }

    private fun fight(agent: Agent, blocks: LiveBlocks) {
        kotlin.navigator = agent.navigator
        if (agent.skills.voidRescue?.isRescuing == true) return rest()
        if (kotlin.target != null) kotlin.disengage()
        watchLanding()
        val isProvoked = isFighting || engaged != null || ticks <= hurtAt + GRUDGE_TICKS
        if (!isProvoked && !rules.hunts) return
        look(agent)
        if (!isProvoked && opponents.isEmpty()) return near.clear()
        val terrain = blocks.terrainAt(player.blockPosition(), canSprint = true) ?: return leaveToKotlin(agent)
        val fighter = fighter(blocks.registry)
        val isEating = agent.skills.eat?.wantsToEat == true
        fighter.senses.show(player, near.values)
        (player as NativeMover).let {
            it.copyTo(fighter.body.player)
            it.nativeTraits().write(fighter.body.traits)
        }
        fighter.body.setView(body.sentRotation, body.movementYRot, player.blockInteractionRange())
        fighter.stand(
            id = player.id,
            reach = kotlin.minReach()..kotlin.maxReach(),
            strength = body.attackStrength,
            engaged = engaged?.id,
            attacker = attacker?.takeIf(kotlin::valid)?.id,
            isHurt = isHurt,
            isUsingItem = body.isUsingItem,
            isEating = isEating,
        )
        isFighting = true
        when (fighter.tick(terrain)) {
            NativeStep.STAND -> letGo()
            NativeStep.PRESS -> press(agent, fighter)
            NativeStep.CHASE -> agent.walkTo(fighter.chase, CHASE_RADIUS)
        }
        if (!isEating) held?.let(body::selectHotbarSlot)
    }

    private fun press(agent: Agent, fighter: NativeFighter) {
        agent.press(fighter.body.input(body.inputYRot), exact = false)
        val purpose = if (fighter.body.isFlick) LookPurpose.STEER else LookPurpose.AIM
        fighter.body.look?.let { body.look(it, purpose) }
    }

    private fun fighter(registry: NativeRegistry): NativeFighter {
        fighter?.takeIf { this.registry === registry }?.let { return it }
        this.registry = registry
        val rules = rules.copy(oldCombat = kotlin.cpsMode)
        val seed = kotlin.random.nextLong()
        return NativeFighter(NativeSenses(registry), this, kotlin.skillLevel, kotlin.personality, rules, seed).also {
            lists.weigh(it)
            fighter = it
        }
    }

    /**
     * Notes who and what is around, and who of them it may fight.
     */
    private fun look(agent: Agent) {
        situation = null
        near.clear()
        opponents.clear()
        val range = max(rules.range * LOST_RANGE, NEAR)
        for (other in body.players()) {
            if (other === player || other.isSpectator || other.distanceToSqr(player) > range * range) continue
            near[other.id] = other
            val isOpponent = agent.senses?.isOpponent(other) ?: !other.isInvisible
            if (rules.hunts && isOpponent && kotlin.valid(other)) opponents += other.id
        }
        val around = player.boundingBox.inflate(NEAR)
        for (other in body.level.getEntities(player, around) { it !is Player && it.matters() }) near[other.id] = other
        for (fought in listOfNotNull(engaged, attacker?.takeIf(kotlin::valid))) near[fought.id] = fought
    }

    private fun Entity.matters(): Boolean = this is LivingEntity || this is Projectile || this is EndCrystal

    private fun watchLanding() {
        val landing = landing ?: return
        landing.damage()?.let(kotlin.tally::hit)
        if (landing.isOver(ticks)) this.landing = null
    }

    private fun rest() {
        if (!isFighting) return
        fighter?.rest()
        letGo()
    }

    private fun letGo() {
        isFighting = false
        if (held != null) body.releaseHotbarSlot()
        held = null
        landing = null
        situation = null
        near.clear()
    }

    override fun isOpponent(entity: Int): Boolean = entity in opponents

    override fun isCooling(slot: Int): Boolean = player.cooldowns.isOnCooldown(player.inventory.getItem(slot))

    override fun select(slot: Int) {
        held = slot
        body.selectHotbarSlot(slot)
    }

    override fun swap(slot: Int, hotbar: Int) {
        if (hotbar == Inventory.SLOT_OFFHAND) body.swapWithOffhand(slot) else body.swapWithHotbar(slot, hotbar)
    }

    override fun attack(entity: Int) {
        val struck = near[entity] ?: return
        if (!kotlin.navigator.canHit(struck)) return
        if (struck is LivingEntity) landing = Landing(struck, ticks)
        body.attack(struck)
    }

    override fun swing(): Unit = body.swing(InteractionHand.MAIN_HAND)

    override fun useItem(hand: InteractionHand): NativeUse {
        val isHeld = player.getItemInHand(hand).isHeldToUse()
        val isUsed = if (isHeld) body.startUsingItem(hand) else body.useItem(hand)
        return when {
            !isUsed -> NativeUse.REFUSED
            isHeld || body.isUsingItem -> NativeUse.HELD
            else -> NativeUse.DONE
        }
    }

    /** @agent claude-opus-5-6 */
    private fun ItemStack.isHeldToUse(): Boolean = when {
        isOf(Items.MUSHROOM_STEW) -> !rules.instantSoup
        isSword || isOf(Items.BOW) || blocksAttacks || canThrow || consumeTicks > 0 -> true
        else -> chargeTicks > 0 && chargedProjectiles.isEmpty()
    }

    override fun useItemOn(hit: BlockHitResult): Boolean =
        kotlin.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)

    override fun releaseItem(): Unit = body.releaseUsingItem()

    override fun score(kind: Int, index: Int, candidate: NativeCandidate): Double {
        val entity = near[candidate.entity] as? LivingEntity ?: return 0.0
        return when (kind) {
            HostScores.MOVES -> lists.moves[index].of(move(candidate, entity))
            HostScores.TARGETS -> lists.targets[index].of(
                Opponent(
                    entity, candidate.distance, candidate.reach,
                    isEngaged = candidate.has(0), isVulnerable = candidate.has(1), isAtEdge = candidate.has(2),
                ),
            )
            else -> lists.blasts[index].of(
                Blast(
                    candidate.position, entity, targetDistance = candidate.distance, selfDistance = candidate.reach,
                    isCovered = candidate.has(0), isExposed = candidate.has(1),
                ),
            )
        }
    }

    private fun move(candidate: NativeCandidate, target: LivingEntity): Move {
        val situation = situation?.takeIf { it.target === target } ?: Situation(
            body.level, rules, target, others(target), candidate.distance, candidate.has(0),
            listOfNotNull(kotlin.footwork.blastThreat(player.position(), target)),
        ).also { situation = it }
        return Move(candidate.forward, candidate.left, candidate.position, candidate.has(1), situation, danger = 0.0)
    }

    private fun others(target: LivingEntity): List<LivingEntity> =
        agent?.let { kotlin.nearbyFlankers(it, target) }.orEmpty()

    override fun decided(entity: Int?, score: Double, reason: String) {
        val agent = agent ?: return
        if (entity != null) {
            near[entity]?.let { agent.decide("focus ${it.scoreboardName}", score, reason) }
        } else if (reason != explained && ticks >= explainAt) {
            explained = reason
            explainAt = ticks + EXPLAIN_TICKS
            agent.decide("move", score, reason)
        }
    }

    private companion object {
        const val KIT_TICKS = 20L
        const val GRUDGE_TICKS = 200L
        const val EXPLAIN_TICKS = 20L
        const val CHASE_RADIUS = 2.0
        const val LOST_RANGE = 1.5
        const val NEAR = 24.0
    }
}
