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
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * A respawn anchor beside the target, charged with glowstone and set off: outside the nether a charged anchor
 * explodes when used with anything else. Gives up after a few tries; never in the nether, where anchors set spawn.
 *
 * From LiquidBounce: [GameBotBlitz.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBlitz.kt#L128-L128)
 *
 * @agent claude-opus-5-5
 */
internal class Anchor(cooldown: Int) : Technique(Skill.ANCHOR, 46, cooldown) {

    private var anchor = BlockPos.ZERO
    private var placing = false
    private var since = 0L
    private var phaseAt = 0L
    private var useAt = 0L
    private var tries = 0
    private var charged = false
    private var covered = false
    private var coverFace: Direction? = null
    private var coverAt = 0L

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val dist = fight.distance()
        if (dist > RANGE || fight.body.level.dimension() == Level.NETHER || !fight.player.onGround()) return false
        val hasMelee = fight.hands.mainHand.isBlade || fight.hands.has { it.isBlade }
        val targetTotem = target.offhandItem.isOf(Items.TOTEM_OF_UNDYING)
        val lethalMelee = hasMelee && !targetTotem && Striking.life(target) <= LETHAL_MELEE_HP
        val closeReady = dist < PLACE_MIN_DIST && target.hurtTime == 0 && fight.body.attackStrength >= 0.65f
        if (lethalMelee || closeReady || !fight.hands.has { it.isOf(Items.GLOWSTONE) }) return false
        val spot = spot(fight) ?: return false
        return safeUncovered(fight) || Striking.life(fight.player) > COVERED_MIN_HP && coverSide(fight, spot) != null
    }

    /** @agent gemini-4-neon */
    private fun safeUncovered(fight: BuiltInFight): Boolean {
        val hp = Striking.life(fight.player)
        return hp > SELF_BLAST_MIN_HP || fight.hands.offHand.isOf(Items.TOTEM_OF_UNDYING) && hp > 5.0
    }

    private fun isAnchor(fight: BuiltInFight, pos: BlockPos) =
        fight.body.level.getBlockState(pos).`is`(Blocks.RESPAWN_ANCHOR)

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun spot(fight: BuiltInFight): BlockPos? {
        val target = fight.target ?: return null
        val anchors = fight.hands.has { it.isOf(Items.RESPAWN_ANCHOR) }
        val cells = Blasts.around(Building.landing(fight, target)).filter { cell ->
            val isFree = anchors && Building.air(fight, cell) && Building.solid(fight, cell.below()) &&
                !Building.occupied(fight, cell, 1)
            (isFree || isAnchor(fight, cell)) && fight.mayPlace(cell)
        }
        return Blasts.best(fight, cells) { fight.blast(Vec3.atCenterOf(it), target, isCovered = false) }
    }

    override fun begin(fight: BuiltInFight) {
        anchor = spot(fight) ?: BlockPos.ZERO
        since = fight.tick
        phaseAt = fight.tick
        useAt = fight.tick
        tries = 0
        charged = false
        covered = false
        coverFace = null
        placing = !isAnchor(fight, anchor)
        fight.attackHeld = true
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        if (fight.tick - since > MAX_TICKS || !placing && !isAnchor(fight, anchor)) return false
        val reach = fight.player.blockInteractionRange() + 0.8
        if (Vec3.atCenterOf(anchor).distanceTo(fight.player.eyePosition) > reach) return false
        if (fight.distance() < KEEP_BLAST_DIST) {
            fight.moveControlled = true
            fight.backOff()
        }
        if (placing) return place(fight)
        val item: (ItemStack) -> Boolean =
            if (charged) { stack -> !stack.isOf(Items.GLOWSTONE) } else { stack -> stack.isOf(Items.GLOWSTONE) }
        return coverFace?.let { cover(fight, it) } ?: run {
            if (!fight.hands.hold(item)) return@run false
            fight.lookAt(Building.top(anchor), 4.0)
            fight.tick < useAt || detonateOrCharge(fight)
        }
    }

    private fun detonateOrCharge(fight: BuiltInFight): Boolean {
        if (startAnchorCover(fight)) return true
        if (!fight.navigator.canClick(anchor, Direction.UP)) return true
        if (tries++ >= TRIES) return false
        if (!fight.clickLands()) {
            useAt = fight.tick + 1
            return true
        }
        if (Building.placeOn(fight, anchor, Direction.UP) && !charged) {
            charged = true
            useAt = fight.tick + fight.random.nextInt(1, 3) + fight.slow(0, 10)
            return true
        }
        useAt = fight.tick + fight.random.nextInt(1, 3)
        return true
    }

    /** @agent gemini-4-neon */
    private fun startAnchorCover(fight: BuiltInFight): Boolean {
        if (!charged || covered) return false
        covered = true
        if (safeUncovered(fight) && fight.random.nextDouble() >= minOf(1.0, fight.skillLevel.technique)) return false
        coverFace = coverSide(fight)
        coverAt = fight.tick
        return coverFace != null
    }

    private fun place(fight: BuiltInFight): Boolean {
        if (!fight.hands.hold { it.isOf(Items.RESPAWN_ANCHOR) }) return false
        val below = anchor.below()
        fight.lookAt(Building.top(below), 4.0)
        if (!Building.air(fight, anchor)) return false
        if (!fight.navigator.canClick(below, Direction.UP)) return true
        if (!fight.clickLands() || !Building.placeOn(fight, below, Direction.UP)) return true
        placing = false
        phaseAt = fight.tick
        useAt = fight.tick + 1
        return true
    }

    /**
     * The anchor's side towards the fighter when a block fits over solid ground there, else null.
     *
     * @agent gemini-4-neon
     */
    private fun coverSide(fight: BuiltInFight, pos: BlockPos = anchor): Direction? {
        val face = Building.towards(Vec3.atBottomCenterOf(pos), fight.player.position())
        val cell = pos.relative(face)
        return face.takeIf {
            fight.mayPlace(cell) && Building.air(fight, cell) &&
                Building.solid(fight, cell.below()) && !Building.occupied(fight, cell, 1)
        }
    }

    /**
     * Puts a cover block on the floor cell beside the anchor on [face] without clicking the charged anchor itself
     * (which would detonate or double-charge it), then detonates the anchor.
     *
     * @agent gemini-4-neon
     */
    private fun cover(fight: BuiltInFight, face: Direction): Boolean {
        val held = fight.hands.hold { it.isOf(Items.OBSIDIAN) } || fight.hands.hold { it.isBuildingBlock } ||
            fight.hands.hold { it.isOf(Items.GLOWSTONE) }
        val cell = anchor.relative(face)
        val below = cell.below()
        fight.lookAt(Building.top(below), 4.0)
        val turning = !fight.navigator.canClick(below, Direction.UP)
        if (held && Building.air(fight, cell) && turning && fight.tick - coverAt < 10) return true
        if (held && !turning && Building.air(fight, cell)) Building.placeOn(fight, below, Direction.UP)
        coverFace = null
        useAt = fight.tick + 1
        return true
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    companion object {
        private const val RANGE = 5.5
        private const val PLACE_MIN_DIST = 3.2
        private const val KEEP_BLAST_DIST = 3.6
        private const val SELF_BLAST_MIN_HP = 10.0
        private const val COVERED_MIN_HP = 6.0
        private const val LETHAL_MELEE_HP = 8.0
        private const val MAX_TICKS = 40

        /**
         * A charge and the use that sets it off, with room for misses.
         */
        private const val TRIES = 6

        /**
         * Center of a nearby respawn anchor that threatens the fighter more than [target], else null.
         *
         * @agent gemini-4-neon
         */
        fun nearbyThreat(fight: BuiltInFight, here: Vec3, target: LivingEntity): Vec3? {
            if (fight.runner.active?.kind == Skill.ANCHOR || Skill.ANCHOR !in fight.rules.skills) return null
            val level = fight.body.level
            if (fight.body.isCombat1_8 || level.mechanics == Mechanics.V1_8 || level.dimension() == Level.NETHER) {
                return null
            }
            val feet = fight.player.blockPosition()
            val targetPos = target.position()
            for (dx in -3..3) for (dz in -3..3) {
                anchorThreatInColumn(level, feet.offset(dx, 0, dz), here, targetPos)?.let { return it }
            }
            return null
        }

        private fun anchorThreatInColumn(level: Level, base: BlockPos, here: Vec3, targetPos: Vec3): Vec3? {
            for (dy in 0..1) {
                val pos = base.above(dy)
                if (!level.getBlockState(pos).`is`(Blocks.RESPAWN_ANCHOR)) continue
                val center = Vec3.atCenterOf(pos)
                val selfDist = center.distanceTo(here)
                if (selfDist < 4.5 && selfDist <= center.distanceTo(targetPos) + 0.6) return center
            }
            return null
        }
    }
}
