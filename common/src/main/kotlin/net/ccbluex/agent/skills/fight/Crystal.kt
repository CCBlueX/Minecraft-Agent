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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Items

/**
 * Obsidian beside the target, a crystal on it, and the crystal hit at once; crystals already there get hit too.
 *
 * From LiquidBounce: [GameBotBlitz.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBlitz.kt#L904-L935)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Crystal : Technique(Skill.CRYSTAL, 45, 16) {

    private enum class Phase { OBSIDIAN, PLACE, HIT }

    private var phase = Phase.HIT
    private var base = BlockPos.ZERO
    private var since = 0L
    private var phaseAt = 0L

    /**
     * Holds the pop while the target's raised shield faces the crystal.
     */
    private var wary = false
    private var axing = false

    /**
     * Ticks the crystal stands before the hit: none on hard.
     */
    private var arm = 0

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val dist = fight.distance()
        if (dist > RANGE) return false
        val safeHp = fight.hands.offHand.protectsFromDeath ||
            Striking.life(fight.player) > SELF_BLAST_MIN_HP
        if (!safeHp) return false
        if (existing(fight) != null) return true
        if (!fight.player.onGround()) return false
        val lethalMelee = (fight.hands.mainHand.isBlade ||
            fight.hands.has { it.isBlade }) && Striking.life(target) <= LETHAL_MELEE_HP
        if (lethalMelee) return false
        if (dist < PLACE_MIN_DIST && target.hurtTime == 0 && fight.body.attackStrength >= 0.8f) return false
        return fight.hands.has { it.isOf(Items.END_CRYSTAL) } && spot(fight) != null
    }

    /** @agent claude-opus-5-6 */
    private fun existing(fight: BuiltInFight): EndCrystal? {
        val target = fight.target ?: return null
        val here = fight.player.position()
        return fight.body.level.getEntitiesOfClass(EndCrystal::class.java, target.boundingBox.inflate(3.5))
            .firstOrNull { crystal ->
                val selfDist = crystal.position().distanceTo(here)
                val targetDist = crystal.position().distanceTo(target.position())
                val selfBelow = here.y < crystal.y - 0.25
                val targetExposed = target.y >= crystal.y - 0.25 || !target.onGround()
                val selfSafe = selfDist >= Blasts.SAFE_DISTANCE &&
                    (selfBelow && targetExposed || targetDist <= selfDist - 0.35)
                fight.inReach(crystal) && selfSafe && !Blasts.throwsOff(fight, crystal.position())
            }
    }

    private fun crystalBase(fight: BuiltInFight, pos: BlockPos): Boolean =
        fight.body.level.getBlockState(pos).let { it.`is`(Blocks.OBSIDIAN) || it.`is`(Blocks.BEDROCK) }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun spot(fight: BuiltInFight): BlockPos? {
        val target = fight.target ?: return null
        val feet = Building.landing(fight, target)
        val obsidian = fight.hands.has { it.isOf(Items.OBSIDIAN) }
        val busy = fight.distance() < FLAT_MELEE_SKIP_DIST
        val isCharged = fight.body.attackStrength >= 0.7f
        val cells = (Blasts.around(feet.below()) + Blasts.around(feet)).filter { block ->
            val hasBase = crystalBase(fight, block)
            val isFlat = busy && (!hasBase || isCharged) && target.onGround() && target.y < Building.top(block).y - 0.25
            !isFlat && isSpotPlaceable(fight, block, hasBase, block.y == feet.y && obsidian)
        }
        return Blasts.best(fight, cells) { block ->
            val top = Building.top(block)
            fight.blast(top, target, isCovered = fight.player.y < top.y - 0.25)
        }
    }

    private fun isSpotPlaceable(
        fight: BuiltInFight,
        block: BlockPos,
        hasBase: Boolean,
        canPlaceObsidian: Boolean,
    ): Boolean {
        val usable = hasBase || canPlaceObsidian && Building.air(fight, block) &&
            Building.solid(fight, block.below()) && !Building.occupied(fight, block, 1)
        val clearAbove = Building.air(fight, block.above()) && Building.air(fight, block.above(2))
        val legal = fight.mayPlace(block.above()) && (hasBase || fight.mayPlace(block))
        return usable && clearAbove && legal && !Building.occupied(fight, block.above(), 2)
    }

    override fun begin(fight: BuiltInFight) {
        since = fight.tick
        wary = fight.random.nextDouble() < minOf(1.0, fight.skillLevel.technique)
        axing = false
        arm = fight.slow(0, 10)
        val spot = if (existing(fight) == null) spot(fight) else null
        if (spot == null) {
            phase = Phase.HIT
        } else {
            base = spot
            phase = if (crystalBase(fight, spot)) Phase.PLACE else Phase.OBSIDIAN
        }
        phaseAt = fight.tick
        fight.attackHeld = true
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (fight.tick - since > (if (axing) 24 else 12) + arm) return false
        if (fight.distance() < KEEP_BLAST_DIST) {
            fight.moveControlled = true
            fight.backOff()
        }
        return when (phase) {
            Phase.OBSIDIAN -> tickObsidian(fight)
            Phase.PLACE -> tickPlace(fight)
            Phase.HIT -> tickHit(fight, target)
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun isOutOfReach(fight: BuiltInFight, block: BlockPos): Boolean =
        Building.top(block).distanceTo(fight.player.eyePosition) > fight.player.blockInteractionRange() + 0.7

    private fun tickObsidian(fight: BuiltInFight): Boolean {
        if (!fight.hands.hold { it.isOf(Items.OBSIDIAN) }) return false
        if (isOutOfReach(fight, base.below())) return false
        if (place(fight, base.below())) next(fight, Phase.PLACE)
        return true
    }

    private fun tickPlace(fight: BuiltInFight): Boolean {
        if (!fight.hands.hold { it.isOf(Items.END_CRYSTAL) }) return false
        if (isOutOfReach(fight, base)) return false
        if (place(fight, base)) next(fight, Phase.HIT)
        return true
    }

    private fun tickHit(fight: BuiltInFight, target: LivingEntity): Boolean {
        val crystal = existing(fight) ?: return fight.tick - phaseAt < 3
        val point = crystal.position().add(0.0, 1.0, 0.0)
        if (shouldDelayDetonate(fight, target, crystal, point)) return true
        if (wary && Shielding.targetBlocking(fight) && faces(target, crystal.position())) {
            breakShieldForBlast(fight, target)
            return true
        }
        val rotation = Aiming.rotation(fight.player.eyePosition, point)
        fight.lookAt(rotation, 4.0)
        if (!fight.aimed(rotation, 12.0)) return true
        fight.hands.holdPrimary()
        if (fight.inReach(crystal)) fight.strike(crystal)
        return false
    }

    private fun shouldDelayDetonate(
        fight: BuiltInFight,
        target: LivingEntity,
        crystal: EndCrystal,
        point: Vec3,
    ): Boolean {
        val selfDist = crystal.position().distanceTo(fight.player.position())
        val targetDist = crystal.position().distanceTo(target.position())
        val selfBelow = fight.player.y < crystal.y - 0.25
        if (!selfBelow && (selfDist < BACK_OFF_DIST || selfDist < targetDist + 0.25)) {
            fight.moveControlled = true
            fight.backOff()
            fight.lookAt(point, 4.0)
            if (selfDist < SAFE_DETONATE_DIST && fight.tick - phaseAt < arm + 4) return true
        }
        if (fight.tick - phaseAt < arm) {
            fight.lookAt(point, 4.0)
            return true
        }
        return false
    }

    /** @agent claude-opus-5-6 */
    private fun breakShieldForBlast(fight: BuiltInFight, target: LivingEntity) {
        if (!Shielding.canStun(fight) || !Shielding.holdShieldBreaker(fight)) return
        axing = true
        if (fight.inReach(target) && fight.aimedAt(target)) {
            val ticks = Shielding.stunTicks(fight, target)
            fight.strike(target)
            if (!Shielding.targetBlocking(fight)) Shielding.stun(fight, ticks)
        }
    }

    private fun next(fight: BuiltInFight, phase: Phase) {
        this.phase = phase
        phaseAt = fight.tick
    }

    /**
     * Whether [point] is in front of [entity], where its shield blocks explosions.
     */
    private fun faces(entity: LivingEntity, point: Vec3): Boolean {
        val view = entity.getViewVector(1f).multiply(1.0, 0.0, 1.0)
        return view.dot(point.subtract(entity.position()).multiply(1.0, 0.0, 1.0)) > 0
    }

    /**
     * Clicks the top of [against] with what is held once looking at it; false while it still turns or misses.
     */
    private fun place(fight: BuiltInFight, against: BlockPos): Boolean {
        fight.lookAt(Building.top(against), 4.0)
        if (!fight.navigator.canClick(against, Direction.UP)) return false
        return fight.clickLands() && Building.placeOn(fight, against, Direction.UP)
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val RANGE = 5.5
        const val PLACE_MIN_DIST = 2.7
        const val FLAT_MELEE_SKIP_DIST = 3.9
        const val SAFE_DETONATE_DIST = 2.8
        const val BACK_OFF_DIST = 3.1
        const val KEEP_BLAST_DIST = 3.5
        const val SELF_BLAST_MIN_HP = 10.0
        const val LETHAL_MELEE_HP = 8.0
    }
}
