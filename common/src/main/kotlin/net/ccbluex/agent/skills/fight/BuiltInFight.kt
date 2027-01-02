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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.shoot.AimControl
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.Projectile
import net.ccbluex.agent.world.item.Items
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A fighter on the agent's body: a target, its delayed and noisy aim, the movement, the clicks and the skill
 * scheduler. One tick runs: target, hit reaction, skills, aim, movement, attack, then the keys and the look.
 * [Footwork] moves, [Striking] hits; the skills reach into this class for everything else.
 *
 * From LiquidBounce: [HurtTimeSync.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/killaura/features/HurtTimeSync.kt#L56-L72)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class BuiltInFight(
    val body: AgentBody,
    val skillLevel: SkillLevel,
    val personality: Personality,
    override val rules: Rules,
    val random: Random = Random(),
    val clock: () -> Long = System::currentTimeMillis,
    val tactics: Tactics = Tactics.DEFAULT,
) : RuledFight {

    val player: Player get() = body.player
    val style: FightingStyle get() = personality.fighting
    val use: SkillLevel.Use = skillLevel.use(rules.blastWeight)
    val hands = Hands(body, rules.oldCombat)
    val eyes = EyeTrail()
    val runner = SkillRunner(skillsFor(rules))
    val striking = Striking(this)
    val footwork = Footwork(this)

    /**
     * Watches the target and who is close to it for the [Bow]; null when the rules take that away.
     */
    val aimControl: AimControl? = if (Skill.BOW in rules.skills) AimControl(body) else null
    val tally = Tally()

    /**
     * Ticks this fight has run.
     */
    var tick = 0L
        private set

    /**
     * The agent's navigator, the way every click of the fight goes out; set every tick.
     */
    lateinit var navigator: Navigator

    val latencyTicks: Int get() = (body.latencyMillis / 50).coerceAtMost(2)
    val cpsMode: Boolean get() = body.isCombat1_8 || rules.oldCombat
    val cps: Double = rules.cps * skillLevel.cps
    val critChance: Double = if (rules.crits) min(1.0, rules.critChance * skillLevel.technique) else 0.0
    val wtapChance: Double get() = min(1.0, rules.wtapChance * skillLevel.technique * style.wtap)
    val reaction: Int = max(0, (rules.reaction * skillLevel.reaction).roundToInt())

    private var engaged: LivingEntity? = null
    override var target: LivingEntity? = null
        private set

    /**
     * Other live opponents within melee-flank range this tick, besides [target].
     */
    var flankers: List<LivingEntity> = emptyList()
        private set
    var focus: LivingEntity? = null
        private set
    private var seen = 0
    private var attacker: LivingEntity? = null
    private var attackedAt = 0L
    private var attackerUntil = 0L
    internal val recentAttackers = HashMap<Int, Long>()
    private var hurt = false
    private var fighting = false

    /**
     * The target's recent positions, newest first.
     */
    private val trail = ArrayDeque<Vec3>()

    var forward = 0f
    var strafe = 0f
    var jump = false
    var sprint = false
    var sneak = false

    /**
     * A skill set the movement keys this tick.
     */
    var moveControlled = false

    /**
     * A skill keeps the fighter from hitting this tick.
     */
    var attackHeld = false

    /**
     * The rotation the server has, which the fighter's aim checks read.
     */
    val yRot: Float get() = body.sentRotation.yRot
    val xRot: Float get() = body.sentRotation.xRot
    private var look: ViewRotation? = null
    private var lookSpeed = 1.0

    /**
     * Where the fighter turns this tick, with the noise of its hand.
     */
    private var aimRotation: ViewRotation? = null

    /**
     * Until when the target's shield is down after an axe hit.
     */
    var stunUntil = 0L

    /**
     * When the off-hand totem last popped.
     */
    var poppedAt = -1000L
        private set
    private var hadTotem = false

    /**
     * Whether the agent's eating ability wants to eat now, so the heal skills leave it alone.
     */
    var eatWanted = false
        private set

    /**
     * Straight down as this fighter looks it: a little short of the 90 degrees a hand never stops at.
     */
    var down = DOWN_MOST
        private set

    override val isHealing: Boolean get() = runner.active?.heals == true
    override val isBusy: Boolean get() = runner.active != null
    override val stats: Stats get() = tally.snapshot()

    override fun engage(target: LivingEntity) {
        engaged = target
    }

    override fun disengage() {
        engaged = null
        target = null
        stand()
    }

    /** @agent gemini-4-neon */
    override fun damaged(agent: Agent, attacker: Entity?) {
        val living = enemyBehind(agent, attacker)
        if (living != null) {
            this.attacker = living
            attackedAt = tick
            attackerUntil = tick + ATTACKER_TICKS
            recentAttackers[living.id] = attackerUntil
        }
        tally.hurt()
        hurt = true
    }

    /**
     * Who to hold a hit by [attacker] against: whoever shot it, but never a teammate.
     *
     * @agent gemini-4-neon
     */
    fun enemyBehind(agent: Agent, attacker: Entity?): LivingEntity? {
        val source = (attacker as? Projectile)?.owner ?: attacker
        return (source as? LivingEntity)?.takeUnless { it === player || agent.senses?.isTeammate(it) == true }
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(agent: Agent) {
        tick++
        navigator = agent.navigator
        eatWanted = agent.skills.eat?.wantsToEat == true
        eyes.record(clock(), player.eyePosition)
        val hit = hurt
        hurt = false
        updateTotem()
        resetInputs()
        if (agent.skills.voidRescue?.isRescuing == true) return stand()

        val target = trackTarget(agent) ?: return stand()
        flankers = nearbyFlankers(agent, target)
        refreshHands()
        seen++
        recordTrail(target.position())
        aimControl?.let { watch(target, it) }

        val reacted = seen > reaction
        if (hit) footwork.reactToHit()
        if (eatWanted) runner.end(this) else runner.run(this, isReacted = reacted)
        if (runner.active != null) footwork.clearBlockHit()
        val focus = pickFocus(agent, target)
        if (focus !== target) flankers = nearbyFlankers(agent, focus)
        this.focus = focus
        aim(focus, reacted)
        if (!moveControlled) footwork.move(agent, focus)
        if (eatWanted && (body.isUsingItem || player.health > MEAL_HP || distance() > MEAL_RANGE)) attackHeld = true
        if (!attackHeld && reacted && rules.attacks) striking.attack(focus)
        if (!moveControlled && !footwork.chasing) footwork.blockHit()
        striking.watchLanding()
        apply(agent, focus)
        if (!eatWanted) hands.tick()
    }

    private fun refreshHands() {
        if (!eatWanted && runner.active == null && !body.isUsingItem &&
            (!hands.holding || tick % PRIMARY_REFRESH_TICKS == 0L)
        ) {
            hands.holdPrimary()
        }
    }

    private fun updateTotem() {
        val totem = hands.offHand.isOf(Items.TOTEM_OF_UNDYING)
        if (hadTotem && !totem && player.health > 0) poppedAt = tick
        hadTotem = totem
    }

    /** @agent gemini-4-neon */
    private fun trackTarget(agent: Agent): LivingEntity? {
        val found = findTarget(agent)
        if (found !== target) {
            target = found
            seen = 0
            stunUntil = 0L
            trail.clear()
        }
        if (found != null && !fighting) {
            down = DOWN_MOST - random.nextFloat() * DOWN_SPREAD
            fighting = true
        }
        return found
    }

    /**
     * @agent gemini-4-neon
     */
    private fun watch(target: LivingEntity, aimControl: AimControl) {
        if (Ranged.bowLoaded(this)) {
            val players = body.players().filter { it.distanceToSqr(target) < NEARBY * NEARBY }
            val watched = if (target is Player && players.none { it.uuid == target.uuid }) {
                players + target
            } else {
                players
            }
            aimControl.tick(watched)
        } else {
            aimControl.clear()
        }
    }

    private fun recordTrail(position: Vec3) {
        trail.addFirst(position)
        if (trail.size > TRAIL) trail.removeLast()
    }

    private fun resetInputs() {
        forward = 0f
        strafe = 0f
        jump = false
        sprint = false
        sneak = false
        moveControlled = false
        attackHeld = false
        look = null
        lookSpeed = 1.0
        flankers = emptyList()
        footwork.startTick()
    }

    /**
     * The engaged target; else whoever hit the fighter lately, or the nearest opponent in sight when hunting.
     *
     * @agent gemini-4-neon
     */
    private fun findTarget(agent: Agent): LivingEntity? {
        val currentEngaged = engaged
        if (currentEngaged != null && !valid(currentEngaged)) {
            engaged = null
            return null
        }
        val fought = rules.range * rules.range * ATTACKER_RANGE
        val recentAttacker = attacker?.takeIf { rules.retaliates && tick < attackerUntil }
            ?.takeIf { valid(it) && it.distanceToSqr(player) <= fought }
        val current = target?.takeIf { valid(it) && (runner.active != null || it.distanceToSqr(player) <= fought) }
        val nearest = if (rules.hunts && currentEngaged == null) nearestOpponent(agent) else null
        val candidates = TargetCandidates(
            engaged = currentEngaged,
            attacker = recentAttacker,
            sinceHit = tick - attackedAt,
            current = current,
            nearest = nearest,
            hunts = rules.hunts,
        )
        return chooseTarget(candidates, { inArea(it) }) { it.distanceTo(player).toDouble() }
    }

    /**
     * Whether a block, crystal, anchor or bucket may go at [pos]: inside the rules' area, or anywhere while engaged.
     */
    fun mayPlace(pos: BlockPos): Boolean = engaged != null || rules.area?.contains(Vec3.atCenterOf(pos)) != false

    fun valid(entity: LivingEntity): Boolean {
        if (entity === player || entity.isRemoved || !entity.isAlive || entity.level() !== body.level) return false
        if (entity is Player) return !entity.isSpectator && !entity.isCreative
        return true
    }

    /**
     * Lets go of the item in use. The game's client takes no click in that tick, so the next hit waits for another.
     *
     * @agent claude-opus-5-6
     */
    fun releaseItem() {
        if (!body.isUsingItem) return
        body.releaseUsingItem()
        attackHeld = true
    }

    /**
     * Lets go of the body: ends the skill and any use, leaves the hotbar and the keys to others.
     *
     * @agent gemini-4-neon
     */
    private fun stand() {
        if (!fighting) return
        fighting = false
        flankers = emptyList()
        focus = null
        stunUntil = 0L
        recentAttackers.clear()
        runner.end(this)
        if (body.isUsingItem) body.releaseUsingItem()
        aimControl?.clear()
        footwork.stop()
        hands.release()
    }

    /**
     * Looks towards [rotation] this tick instead of the target; at [speed] [FLICK] or more as a flick the body has
     * to land now ([LookPurpose.STEER]), slower at the aim's pace.
     */
    fun lookAt(rotation: ViewRotation, speed: Double) {
        look = rotation
        lookSpeed = speed
    }

    fun lookAt(point: Vec3, speed: Double) = lookAt(Aiming.rotation(player.eyePosition, point), speed)

    /**
     * Straight down or up at the current yaw.
     */
    fun lookXRot(xRot: Float, speed: Double) = lookAt(ViewRotation(yRot, xRot), speed)

    private fun aim(target: LivingEntity, isReacted: Boolean) {
        val want = look ?: if (isReacted) Aiming.rotation(player.eyePosition, aimPoint(target)) else null
        aimRotation = want?.let {
            Aiming.jitter(it, skillLevel.noise, random.nextGaussian(), random.nextGaussian())
        }
    }

    /**
     * How the body turns to this tick's look: a flick it has to land now, or an aim.
     */
    val lookPurpose: LookPurpose
        get() = if (lookSpeed >= FLICK) LookPurpose.STEER else LookPurpose.AIM

    /**
     * The target's movement per tick over the last ticks.
     */
    fun targetMotion(): Vec3 = if (trail.size < 3) Vec3.ZERO else trail[0].subtract(trail[2]).scale(0.5)

    fun strike(entity: Entity) = striking.strike(entity)

    private fun apply(agent: Agent, target: LivingEntity) {
        footwork.secure()
        if (!moveControlled && look == null && footwork.chasing) {
            agent.walkTo(target.position(), CHASE_RADIUS)
            return
        }
        agent.press(footwork.input(), exact = false)
        aimRotation?.let { body.look(it, lookPurpose) }
    }

    companion object {
        const val FLICK = 3.0
        private const val TRAIL = 20
        private const val NEARBY = 8.0
        private const val PRIMARY_REFRESH_TICKS = 10L
        private const val ATTACKER_TICKS = 200
        private const val ATTACKER_RANGE = 2.25
        private const val CHASE_RADIUS = 2.0
        private const val MEAL_HP = 4f
        private const val MEAL_RANGE = 3.5
        private const val DOWN_MOST = 89.4f
        private const val DOWN_SPREAD = 3f
    }
}
