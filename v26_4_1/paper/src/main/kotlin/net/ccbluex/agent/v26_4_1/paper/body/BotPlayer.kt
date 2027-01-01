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

package net.ccbluex.agent.v26_4_1.paper.body

import com.mojang.authlib.GameProfile
import io.papermc.paper.event.entity.EntityKnockbackEvent
import net.ccbluex.agent.bukkit.body.Reflect
import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ClientInformation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerPlayerGameMode
import net.minecraft.tags.FluidTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Avatar
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Entity.RemovalReason
import net.minecraft.world.entity.player.Abilities
import net.minecraft.world.item.component.UseEffects
import net.minecraft.world.level.GameType
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.Vec3
import org.bukkit.event.entity.EntityDamageEvent

/**
 * A player on the server that no client controls, set up as Citizens sets up its player NPCs: an empty connection,
 * never in the player list, and taken out of its level's player list once added, so it loads no chunks and takes no
 * part in sleeping, mob spawning or mob targeting. The server runs its player tick (`doTick`, which a client's
 * packets drive for a real player) every tick, moving it by the keys the bot holds.
 *
 * @agent claude-opus-5-5
 */
internal class BotPlayer(level: ServerLevel, profile: GameProfile) :
    ServerPlayer(level.server, level, profile, ClientInformation.createDefault()) {

    var anchored: Boolean = false
        private set
    var knockback: Boolean = false
    var immortal: Boolean = true

    var forward: Float = 0f
    var strafe: Float = 0f
    var jump: Boolean = false
    var sprintKey: Boolean = false
    var holdsSprint: Boolean = false
    var safeWalk: Boolean = false

    private val moveEvents = MoveEvents(this)

    private var anchor: Vec3? = null
    private var resyncVelocity = false
    private var deadTicks = 0
    private var wasJumping = false
    private var attackLanded = false
    private var fullyBlocked = false
    private val tabRemovals = HashMap<ServerPlayer, Int>()

    var tabEntry: Boolean = true
        set(value) {
            field = value
            if (value) {
                tabRemovals.clear()
            } else {
                for (viewer in level().server.playerList.players) tabRemovals[viewer] = tickCount + TAB_ENTRY_TICKS
            }
        }

    init {
        connection = BotConnection.connect(level.server, this)
        Reflect.invoke(SET_GAME_MODE, gameMode, GameType.SURVIVAL, null)
        getAdvancements().clearTriggers()
        getEntityData().set(Avatar.DATA_PLAYER_MODE_CUSTOMISATION, ALL_SKIN_PARTS)
    }

    fun leavePlayerList() = leaveBotPlayerList()

    /**
     * Sends [viewer] the info entry its client needs to spawn the body, and takes it away again once the skin loaded
     * when the body has no [tabEntry].
     */
    fun trackedBy(viewer: ServerPlayer) {
        viewer.connection.send(infoPacket())
        if (!tabEntry) tabRemovals[viewer] = tickCount + TAB_ENTRY_TICKS
    }

    override fun tick() {
        if (resyncVelocity) {
            resyncVelocity = false
            syncVelocity = true
        }
        super.tick()
        if (isRemoved) return
        if (tabRemovals.isNotEmpty()) flushDueTabRemovals(tabRemovals)
        if (isChangingDimension) hasChangedDimension()
        doTick()
        moveEvents.tick()
        val abilities = getAbilities()
        if (onGround() && abilities.flying && !isSpectator) {
            abilities.flying = false
            onUpdateAbilities()
        }
        val anchor = anchor
        if (anchor != null && position() != anchor) {
            setPos(anchor)
            deltaMovement = Vec3.ZERO
        }
        if (isDeadOrDying && ++deadTicks >= CORPSE_TICKS && !isRemoved) {
            discard()
        }
    }

    /**
     * Plugins drop what they keep of a player when it quits, which a body never does, and the metadata and maps they
     * hold it in would keep its world, every chunk of it, once the world unloads. A move to another world keeps the
     * body. Every removal ends here, chunk and world unloads too.
     *
     * Minigames hide a body from the players outside its arena and show it again once it leaves, a few ticks after it
     * went: showing a hidden player sends its tab list entry, listed, which nothing would take away again.
     *
     * @agent gemini-4-neon
     */
    override fun onRemoval(reason: RemovalReason) {
        super.onRemoval(reason)
        if (reason == RemovalReason.CHANGED_DIMENSION) return
        spawned -= this
        tabRemovals.clear()
        cleanupOnRemoval()
    }

    /**
     * A player changes worlds through its client's respawn, which a body has none of. It moves over as the same
     * entity instead, added to the new world as at its spawn: loading no chunks and out of the world's player list;
     * through a portal the chunks there stay for a moment, until the bot holds them itself.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun teleport(transition: TeleportTransition): ServerPlayer? {
        val target = transition.newLevel()
        val old = level()
        if (isRemoved || target === old) return super.teleport(transition)
        old.removePlayerImmediately(this, RemovalReason.CHANGED_DIMENSION)
        unsetRemoved()
        setServerLevel(target)
        val position = transition.position()
        snapTo(position.x, position.y, position.z, transition.yRot(), transition.xRot())
        deltaMovement = Vec3.ZERO
        if (anchored) anchor = position()
        withoutViewDistance(target) { target.addDuringTeleport(this) }
        transition.postTeleportTransition().onTransition(this)
        leavePlayerList()
        return this
    }

    fun setAnchored(anchored: Boolean) {
        this.anchored = anchored
        anchor = if (anchored) position() else null
        isNoGravity = anchored
        deltaMovement = Vec3.ZERO
    }

    fun moveTo(x: Double, y: Double, z: Double, yRot: Float, xRot: Float) {
        if (anchored) anchor = Vec3(x, y, z)
        setPos(x, y, z)
        look(yRot, xRot)
    }

    fun look(yRot: Float, xRot: Float) {
        setYRot(yRot)
        setXRot(xRot)
        setYHeadRot(yRot)
        setYBodyRot(yRot)
    }

    fun applyImpulse(x: Double, y: Double, z: Double) {
        deltaMovement = deltaMovement.add(x, y, z)
        needsSync = true
    }

    override fun isImmobile(): Boolean = anchored || super.isImmobile()

    override fun isClientAuthoritative(): Boolean = false

    override fun isStayingOnGroundSurface(): Boolean = safeWalk || super.isStayingOnGroundSurface()

    /**
     * @agent gemini-4-neon
     */
    override fun serverAiStep() {
        super.serverAiStep()
        updateSprint()
        val (scaledStrafe, scaledForward) = computeScaledInputs(strafe, forward)
        if (isInWater && isShiftKeyDown && isAffectedByFluids) {
            goDownInWater()
        }
        xxa = scaledStrafe
        zza = scaledForward
        flyByKeys()
        setJumping(jump)
        wasJumping = jump
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun updateSprint() {
        val forwardImpulse = forward > FORWARD_IMPULSE
        val slowedByItem = isUsingItem && !isPassenger &&
            !getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).canSprint()
        if (isSprinting) {
            if (isSwimming && shouldStopSwimSprinting(forwardImpulse)) {
                isSprinting = false
            } else if (!isSwimming && shouldStopRunSprinting(forwardImpulse, slowedByItem)) {
                isSprinting = false
            }
            return
        }
        val canStart = (sprintKey || holdsSprint) && forwardImpulse && !slowedByItem &&
            isSprintingPossible(getAbilities().flying)
        val freePose = isEyeInFluid(FluidTags.SWIMMABLE) || !isFallFlying && !isCrouching && !isVisuallyCrawling
        if (canStart && freePose) {
            isSprinting = true
        }
    }

    private fun isSprintingPossible(allowedInShallowWater: Boolean): Boolean =
        !isMobilityRestricted &&
            (vehicle?.canSprint() ?: hasEnoughFoodToDoExhaustiveManoeuvres()) &&
            (allowedInShallowWater || !isInShallowWater)

    private fun shouldStopRunSprinting(forwardImpulse: Boolean, slowedByItem: Boolean): Boolean =
        !isSprintingPossible(getAbilities().flying) || !forwardImpulse || slowedByItem ||
            horizontalCollision && !minorHorizontalCollision

    /**
     * @agent claude-opus-5-6
     */
    private fun shouldStopSwimSprinting(forwardImpulse: Boolean): Boolean =
        !isSprintingPossible(true) || !isInSwimmableLiquid ||
            !forwardImpulse && !onGround() && !isShiftKeyDown

    /**
     * @agent gemini-4-neon
     */
    override fun isHorizontalCollisionMinor(movement: Vec3): Boolean =
        isMinorCollision(xxa, zza, yRot, movement)

    /**
     * @agent gemini-4-neon
     */
    private fun flyByKeys() {
        val abilities = getAbilities()
        val pressed = jump && !wasJumping
        val toggled = if (abilities.mayfly) toggleCreativeFlight(abilities, pressed) else false
        if (pressed && !toggled && !onClimbable()) tryToStartFallFlying()
        if (abilities.flying) {
            val climb = (if (jump) 1 else 0) - (if (isShiftKeyDown) 1 else 0)
            if (climb != 0) {
                deltaMovement = deltaMovement.add(0.0, climb * abilities.flyingSpeed * FLIGHT_CLIMB.toDouble(), 0.0)
            }
        }
    }

    private fun toggleCreativeFlight(abilities: Abilities, pressed: Boolean): Boolean {
        if (isSpectator) {
            val enabled = !abilities.flying
            if (enabled) {
                abilities.flying = true
                onUpdateAbilities()
            }
            return enabled
        }
        if (!pressed || isSwimming || vehicle != null) return false
        if (jumpTriggerTime == 0) {
            jumpTriggerTime = FLIGHT_TOGGLE_TICKS
            return false
        }
        abilities.flying = !abilities.flying
        if (abilities.flying && onGround()) jumpFromGround()
        onUpdateAbilities()
        jumpTriggerTime = 0
        return true
    }

    override fun knockback(
        strength: Double, x: Double, z: Double, source: DamageSource, damage: Float,
        extra: Boolean, attacker: Entity?, cause: EntityKnockbackEvent.Cause,
    ) {
        if (knockback && !anchored) super.knockback(strength, x, z, source, damage, extra, attacker, cause)
    }

    override fun isPushable(): Boolean = knockback && !anchored && super.isPushable()

    override fun push(entity: Entity) {
        if (isPushable()) super.push(entity)
    }

    override fun push(x: Double, y: Double, z: Double) {
        if (isPushable()) super.push(x, y, z)
    }

    override fun push(x: Double, y: Double, z: Double, pushingEntity: Entity?) {
        if (isPushable()) super.push(x, y, z, pushingEntity)
    }

    override fun pushFromExplosion(impulse: Vec3) {
        if (!anchored) applyImpulse(impulse.x, impulse.y, impulse.z)
    }

    override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean {
        val outer = fullyBlocked
        fullyBlocked = false
        val hurt = try {
            super.hurtServer(level, source, amount)
        } finally {
            fullyBlocked = outer
        }
        if (hurt && syncVelocity) {
            syncVelocity = false
            resyncVelocity = true
        }
        if (immortal) health = maxHealth
        return hurt
    }

    @Suppress("DEPRECATION")
    override fun actuallyHurt(level: ServerLevel, source: DamageSource, dmg: Float, event: EntityDamageEvent): Boolean {
        val hurt = super.actuallyHurt(level, source, dmg, event)
        fullyBlocked = hurt && isFullyBlocked(dmg, event.getDamage(EntityDamageEvent.DamageModifier.BLOCKING))
        return hurt
    }

    override fun playHurtSound(source: DamageSource) {
        if (!fullyBlocked) super.playHurtSound(source)
    }

    override fun playSecondaryHurtSound(source: DamageSource) {
        if (!fullyBlocked) super.playSecondaryHurtSound(source)
    }

    override fun die(source: DamageSource) {
        if (immortal) {
            health = maxHealth
            return
        }
        super.die(source)
    }

    override fun setLastHurtMob(target: Entity) {
        super.setLastHurtMob(target)
        attackLanded = true
    }

    fun attackAsPlayer(target: Entity): Boolean {
        swingHand(InteractionHand.MAIN_HAND)
        attackLanded = false
        attack(target)
        return attackLanded
    }

    fun swingHand(hand: InteractionHand) {
        swing(hand, getItemInHand(hand).attackAnimation, false)
    }

    companion object {
        const val NPC_METADATA: String = "NPC"

        /**
         * Every body in a level, which the levels keep out of their player lists. Server thread only.
         */
        val spawned: MutableSet<BotPlayer> = LinkedHashSet()

        private val SET_GAME_MODE = Reflect.method(
            ServerPlayerGameMode::class.java, "setGameModeForPlayer", GameType::class.java, GameType::class.java,
        )
        private const val TAB_ENTRY_TICKS = 2 * SharedConstants.TICKS_PER_SECOND
        private const val ALL_SKIN_PARTS: Byte = 0x7F
        private const val CORPSE_TICKS = SharedConstants.TICKS_PER_SECOND
        private const val FLIGHT_TOGGLE_TICKS = 7
        private const val FLIGHT_CLIMB = 3f
        private const val FORWARD_IMPULSE = 1.0E-5f
    }
}
