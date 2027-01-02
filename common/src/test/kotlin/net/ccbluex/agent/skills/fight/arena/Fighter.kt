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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.fight.BuiltInFight
import net.ccbluex.agent.skills.fight.NativeFight
import net.ccbluex.agent.skills.fight.isSword
import net.ccbluex.agent.skills.voidrescue.VoidRescue
import net.ccbluex.agent.skills.voidrescue.VoidSafety
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.Optional
import java.util.Random
import java.util.UUID

/** @agent claude-opus-5-6 */
internal class Fighter(
    private val arena: Arena,
    val side: Side,
    val kit: Kit,
    start: Vec3,
    facing: Float,
    seed: Long,
) : AgentBody {

    val random = Random(seed)
    val handle = Actor(arena.level, "$side$seed", UUID(random.nextLong(), random.nextLong()), kit.combat1_8)
    override val player: Player = handle.toAgent()
    override val level: Level = player.level()
    private var motion = PlayerMotion(arena.terrain, MotionTraits.DEFAULT)
    override val turning = side.skillLevel.turning()
    private var sent = ViewRotation(facing, 0f)
    private var wanted: Pair<ViewRotation, LookPurpose>? = null
    private var requested: Pair<ViewRotation, LookPurpose>? = null
    private var keys = Input.EMPTY
    private var blocksWithSword = false
    private var lastHeld = ItemStack.EMPTY
    private var softLanding = false
    var diedInVoid = false
        private set
    private var hasLetGo = false

    /**
     * Clicks in a tick in which an item was let go of, which the game's client never makes.
     */
    var clashes = 0
        private set

    val isAlive: Boolean get() = handle.isAlive && !handle.isRemoved

    private val agent: Agent

    init {
        handle.snapTo(start.toMinecraft(), facing, 0f)
        handle.yHeadRot = facing
        handle.setOnGround(true)
        handle.foodData.foodLevel = 20
        arena.level.add(handle)
        kit.equip(handle)
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        val personality = Personality.roll(random)
        val rules = kit.rules.copy(
            hunts = true, range = 48.0, ringCentre = kit.rules.ringCentre?.let { arena.centre },
        )
        agent = Agent(
            body = this,
            navigator = Navigator(Walker(this, arena), Options(), Listener.NONE, Runnable::run),
            skills = Skills(
                fight = if (side.isScripted) {
                    Sparring(arena, this, side.skillLevel, Random(random.nextLong()))
                } else {
                    val builtIn = BuiltInFight(
                        this, side.skillLevel, personality, rules, Random(random.nextLong()), { arena.tick * 50L },
                    )
                    if (arena.isNative) NativeFight(builtIn) else builtIn
                },
                voidRescue = if (arena.isNative) VoidRescue.builtIn() else VoidSafety(),
            ),
            personality = personality,
            skillLevel = side.skillLevel,
        )
        agent.game = Melee(arena, this)
    }

    fun think() {
        hasLetGo = false
        turn()
        if (lastHeld.item !== handle.mainHandItem.item) handle.resetAttackStrengthTicker()
        lastHeld = handle.mainHandItem.copy()
        handle.attackDelay = (20.0 / attribute(Attributes.ATTACK_SPEED, 4.0)).toFloat()
        press(Input.EMPTY, true)
        agent.tick()
    }

    fun blockChanged(pos: BlockPos) = agent.navigator.blockChanged(pos)

    fun move() {
        handle.pass()
        val using = isUsingItem
        val captured = MotionTraits.capture(player)
        val walkingSpeed = if (using) captured.walkingSpeed * 0.2f else captured.walkingSpeed
        if (walkingSpeed != motion.traits.walkingSpeed) {
            val traits = MotionTraits(walkingSpeed, captured.jumpStrength, captured.jumpBoostPower, captured.mechanics)
            motion = PlayerMotion(arena.terrain, traits).also { it.copyFrom(motion) }
        }
        val pushed = handle.deltaMovement
        motion.deltaX = pushed.x
        motion.deltaY = pushed.y
        motion.deltaZ = pushed.z
        motion.isSprinting = handle.isSprinting && !using
        val before = motion.y
        motion.tick(
            yRot = sent.yRot,
            forward = (if (keys.forward) 1 else 0) - (if (keys.backward) 1 else 0),
            strafe = (if (keys.left) 1 else 0) - (if (keys.right) 1 else 0),
            jump = keys.jump, sprint = keys.sprint && !using, sneak = keys.shift || safeWalk,
        )
        safeWalk = false
        sync()
        fall(before)
        if (handle.isUsingItem && handle.ticksLeft <= 0) finishUsing()
    }

    private fun fall(before: Double) {
        if (motion.onGround) {
            val hurt = handle.fallDistance - 3.0
            handle.fallDistance = 0.0
            if (hurt > 0.0 && !softLanding) arena.hurt(this, hurt, null, armored = false)
            softLanding = false
        } else {
            handle.fallDistance += maxOf(0.0, before - motion.y)
        }
        if (motion.y < arena.floor - 24) {
            diedInVoid = true
            handle.health = 0f
            handle.discard()
        }
    }

    private fun sync() {
        handle.setPos(motion.position.toMinecraft())
        handle.deltaMovement = motion.deltaMovement.toMinecraft()
        handle.setOnGround(motion.onGround)
        handle.horizontalCollision = motion.horizontalCollision
        handle.isSprinting = motion.isSprinting
        handle.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
        handle.isShiftKeyDown = keys.shift
        handle.mainSupportingBlockPos = Optional.ofNullable(motion.supportingBlock?.toMinecraft())
        handle.tickCount++
    }

    fun teleport(to: Vec3) {
        motion.reset(to, Vec3.ZERO, onGround = false)
        sync()
        handle.fallDistance = 0.0
        arena.hurt(this, 5.0, null, armored = false)
    }

    fun launched() {
        softLanding = true
    }

    fun damaged(attacker: Fighter?) = agent.damaged(attacker?.player)

    fun attribute(attribute: Attribute, base: Double): Double =
        player.mainHandItem.computeAttribute(attribute, base, EquipmentSlot.MAINHAND)

    private fun turn() {
        requested?.let { wanted = it }
        requested = null
        val (target, purpose) = wanted ?: return
        val turned = turning.turn(sent, target, purpose)
        val yRot = sent.yRot + Mth.wrapDegrees(turned.yRot - sent.yRot)
        sent = ViewRotation(yRot, turned.xRot.coerceIn(-90f, 90f))
        handle.yRot = sent.yRot
        handle.xRot = sent.xRot
        handle.yHeadRot = sent.yRot
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        val rank = RANKS.indexOf(purpose)
        if (rank >= (requested?.second?.let(RANKS::indexOf) ?: -1)) requested = rotation to purpose
    }

    override fun press(input: Input, exact: Boolean) {
        keys = input
    }

    override val sentRotation: ViewRotation get() = sent
    override var safeWalk = false
    override val latencyMillis = 0
    override val traits = BodyTraits(exactSimulation = false, navigatesInMovementTick = false)
    override val teleporter: Teleporter? = null
    override val isCombat1_8: Boolean get() = kit.combat1_8
    override val attackStrength: Float get() = if (isCombat1_8) 1f else handle.getAttackStrengthScale(0.5f)
    override val minAttackReach = 0.0
    override val maxAttackReach = 3.0
    override val isUsingItem: Boolean get() = blocksWithSword || handle.isUsingItem
    override val containerMenu: ContainerMenu? = null

    val isBlocking: Boolean get() = handle.isBlocking

    val halvesDamage: Boolean get() = blocksWithSword

    override fun selectHotbarSlot(slot: Int) {
        if (handle.inventory.selectedSlot == slot) return
        handle.inventory.selectedSlot = slot
        releaseUsingItem()
    }

    override fun releaseHotbarSlot() = Unit

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = swap(inventorySlot, hotbarSlot)

    override fun swapWithOffhand(inventorySlot: Int) = swap(inventorySlot, 40)

    private fun swap(a: Int, b: Int) {
        val moved = handle.inventory.getItem(a)
        handle.inventory.setItem(a, handle.inventory.getItem(b))
        handle.inventory.setItem(b, moved)
    }

    override fun drop(inventorySlot: Int, wholeStack: Boolean) =
        handle.inventory.setItem(inventorySlot, ItemStack.EMPTY)

    private fun click() {
        if (hasLetGo) clashes++
    }

    override fun swing(hand: InteractionHand) {
        click()
        handle.resetAttackStrengthTicker()
    }

    override fun attack(target: Entity) {
        click()
        arena.attack(this, target)
        handle.resetAttackStrengthTicker()
    }

    override fun startUsingItem(hand: InteractionHand): Boolean {
        val stack = player.getItemInHand(hand).toMinecraft()
        if (stack.isEmpty || isUsingItem || handle.cooldowns.isOnCooldown(stack)) return false
        click()
        if (isCombat1_8 && hand == InteractionHand.MAIN_HAND && player.mainHandItem.isSword) {
            blocksWithSword = true
        } else {
            handle.use(hand.toMinecraft())
        }
        return isUsingItem
    }

    override fun releaseUsingItem() {
        hasLetGo = hasLetGo || isUsingItem
        blocksWithSword = false
        if (!handle.isUsingItem) return
        val drawn = handle.useItem.getUseDuration(handle) - handle.ticksLeft
        if (handle.useItem.`is`(Items.BOW) && drawn >= 3) arena.shoot(this, drawn)
        handle.stopUsingItem()
    }

    private fun finishUsing() {
        val eaten = handle.useItem
        if (eaten.`is`(Items.GOLDEN_APPLE)) {
            handle.addEffect(MobEffectInstance(MobEffects.REGENERATION, 100, 1))
            handle.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 2400, 0))
            handle.absorptionAmount = 4f
            eaten.shrink(1)
        }
        handle.stopUsingItem()
    }

    override fun useItem(hand: InteractionHand): Boolean {
        val stack = player.getItemInHand(hand).toMinecraft()
        if (stack.isEmpty || handle.cooldowns.isOnCooldown(stack)) return false
        click()
        if (stack.`is`(Items.MUSHROOM_STEW)) {
            handle.health += 7f
            handle.inventory.setItem(handle.inventory.selectedSlot, ItemStack(Items.BOWL))
            return true
        }
        return arena.throwItem(this, stack)
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        click()
        val stack = player.getItemInHand(hand).toMinecraft()
        if (arena.useBlock(this, stack, hit.blockPos)) return true
        val item = stack.item as? BlockItem ?: return arena.placeCrystal(stack, hit)
        val cell = hit.blockPos.relative(hit.direction)
        if (!arena.isFree(cell)) return false
        arena.setBlock(cell, item.block.defaultBlockState())
        stack.shrink(1)
        return true
    }

    override fun startDestroy(pos: BlockPos, face: Direction) = false
    override fun continueDestroy(pos: BlockPos, face: Direction) = false
    override fun stopDestroy() = Unit
    override fun stab() = Unit
    override fun takeFromContainer(containerSlot: Int) = Unit
    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun closeContainer() = Unit
    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        throw UnsupportedOperationException("a server body predicts with PlayerMotion")

    private companion object {
        val RANKS = listOf(LookPurpose.VIEW, LookPurpose.MOVEMENT, LookPurpose.AIM, LookPurpose.STEER)
    }
}

/** @agent claude-opus-5-6 */
private class Walker(fighter: Fighter, arena: Arena) : Body by fighter {
    override val level: Level = object : Level by fighter.level {
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
            arena.world
    }
}
