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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.games.WayCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.util.Random

/**
 * The Sky Wars activity scores, with void and climbs on the way counted as extra distance.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class PlansTest {

    private val balanced = Personality(0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 1.0, FightingStyle.NONE)
    private val rusher = balanced.copy(aggression = 0.9, caution = 0.1)

    private fun plainWay(distance: Double) = WayCost(distance, 0.0, 0, 0.0, 0)

    private fun voidWay(distance: Double, void: Int) = WayCost(distance, 0.0, void, void.toDouble(), void)

    private fun foe(
        id: Int = 1, distance: Double = 10.0, way: WayCost = plainWay(distance), gear: Double = 10.0,
        health: Double = 20.0, reachable: Boolean = way.bridgeBlocks == 0, busy: Boolean = false,
        maxHealth: Double = 20.0,
    ) = Foe(id, Vec3(distance, 0.0, 0.0), health, gear, true, reachable, way, busy, 0, maxHealth)

    private fun situation(
        health: Double = 20.0, gear: Double = 10.0, blocks: Int = 32, seconds: Int = 120, pearls: Int = 0,
        apples: Int = 0, enemies: List<Foe> = emptyList(), ownChests: List<BlockPos> = emptyList(),
        looted: Boolean = false, middle: Place? = null, middleChests: List<BlockPos> = emptyList(), refill: Int? = null,
        doom: Boolean = false, raids: List<Place> = emptyList(), heldTicks: Int = 0,
        maxHealth: Double = 20.0, hasWeapon: Boolean = true, hasArmor: Boolean = gear > 6.0,
    ) = Situation(
        position = Vec3.ZERO, island = Vec3.ZERO, health = health, gear = gear, blocks = blocks,
        hasWeapon = hasWeapon, pearls = pearls, apples = apples, seconds = seconds, secondsToRefill = refill,
        doom = doom, middle = middle, ownChests = ownChests, middleChests = middleChests, raids = raids,
        enemies = enemies, strayTeammates = emptyList(), digCandidate = null, pickup = null, looted = looted,
        heldTicks = heldTicks, holdTicks = 600, maxHealth = maxHealth, hasArmor = hasArmor,
    )

    private fun List<Plan>.of(activity: Activity) = filter { it.activity == activity }

    private fun hunt(s: Situation, p: Personality, foe: Foe): Plan = Plans.hunt(s, p, foe) ?: fail("no hunt")

    @Test
    fun ownChestsComeFirst() {
        val options = Plans.score(situation(ownChests = listOf(BlockPos(1, 1, 1))), balanced)
        assertEquals(Activity.LOOT, options.maxBy { it.score }.activity)
    }

    @Test
    fun lowWithoutAnAppleStaysHome() {
        val raid = Place(Vec3(20.0, 0.0, 0.0), plainWay(20.0), listOf(BlockPos(20, 0, 0)))
        val low = situation(health = 7.0, raids = listOf(raid))
        assertTrue(Plans.score(low, balanced).of(Activity.RAID).isEmpty())
        val armed = situation(health = 7.0, apples = 1, raids = listOf(raid))
        assertTrue(Plans.score(armed, balanced).of(Activity.RAID).isNotEmpty())
    }

    @Test
    fun rusherLeavesTheLastChestsOnceArmed() {
        val chests = listOf(BlockPos(1, 1, 1))
        val calm = Plans.score(situation(ownChests = chests, looted = true), balanced).of(Activity.LOOT).single()
        val rush = Plans.score(situation(ownChests = chests, looted = true), rusher).of(Activity.LOOT).single()
        assertEquals(Plans.LOOT_SCORE, calm.score)
        assertEquals(Plans.LOOT_SCORE - 30, rush.score, 1e-9)
    }

    @Test
    fun `middle requires readiness without a hard early ban and scales caution smoothly`() {
        val middle = Place(Vec3(30.0, 0.0, 0.0), plainWay(30.0))
        val chests = listOf(BlockPos(30, 0, 0))
        val unarmored = situation(seconds = 30, middle = middle, middleChests = chests, hasArmor = false)
        assertTrue(Plans.score(unarmored, balanced).of(Activity.MIDDLE).isEmpty())
        val early = situation(seconds = 10, middle = middle, middleChests = chests)
        val later = situation(seconds = 90, middle = middle, middleChests = chests)
        val earlyScore = Plans.score(early, balanced).of(Activity.MIDDLE).single().score
        val laterScore = Plans.score(later, balanced).of(Activity.MIDDLE).single().score
        assertTrue(laterScore > earlyScore, "$laterScore > $earlyScore")
    }

    @Test
    fun noHuntUnder14HpUnlessTheFoeIsLower() {
        assertNull(Plans.hunt(situation(health = 12.0), rusher, foe(health = 20.0)))
        assertTrue(Plans.hunt(situation(health = 12.0), rusher, foe(health = 6.0)) != null)
        assertTrue(Plans.hunt(situation(health = 14.0), rusher, foe(health = 20.0)) != null)
    }

    @Test
    fun betterGearedFoesOnlyWhileBusy() {
        assertNull(Plans.hunt(situation(gear = 8.0), rusher, foe(gear = 12.0)))
        assertTrue(Plans.hunt(situation(gear = 8.0), rusher, foe(gear = 12.0, busy = true)) != null)
        assertTrue(Plans.hunt(situation(gear = 12.0), rusher, foe(gear = 12.0)) != null)
    }

    @Test
    fun `hunt requires readiness and scales caution penalty smoothly instead of early ban`() {
        val unlooted = situation(seconds = 10, ownChests = listOf(BlockPos(1, 1, 1)), looted = false)
        assertNull(Plans.hunt(unlooted, rusher, foe(gear = 2.0)))
        val unarmored = situation(seconds = 10, hasArmor = false)
        assertNull(Plans.hunt(unarmored, rusher, foe(gear = 2.0)))
        val readyEarly = hunt(situation(seconds = 10), balanced, foe(gear = 2.0))
        val readyLate = hunt(situation(seconds = 90), balanced, foe(gear = 2.0))
        assertTrue(readyLate.score > readyEarly.score)
    }

    @Test
    fun `hunt health score normalizes by actual maxHealth`() {
        val highCap = hunt(
            situation(health = 30.0, maxHealth = 60.0),
            balanced,
            foe(health = 30.0, maxHealth = 60.0),
        )
        val lowCap = hunt(
            situation(health = 15.0, maxHealth = 30.0),
            balanced,
            foe(health = 15.0, maxHealth = 30.0),
        )
        assertEquals(lowCap.score, highCap.score, 1e-9)
    }

    @Test
    fun theLastFoeIsLookedForInTheMiddleOnceHeld() {
        val middle = Place(Vec3(30.0, 0.0, 0.0), plainWay(30.0))
        val last = listOf(foe(distance = 60.0, gear = 5.0))
        val held = situation(enemies = last, middle = middle, heldTicks = 600)
        assertTrue(Plans.score(held, balanced).of(Activity.DOOM).isNotEmpty())
        assertTrue(Plans.score(situation(enemies = last, middle = middle), balanced).of(Activity.DOOM).isEmpty())
        val geared = situation(enemies = listOf(foe(distance = 60.0, gear = 20.0)), middle = middle, heldTicks = 600)
        assertTrue(Plans.score(geared, balanced).of(Activity.DOOM).isEmpty())
    }

    @Test
    fun retreatsWhenHurtWithAnEnemyNear() {
        val near = listOf(foe(distance = 8.0))
        assertTrue(Plans.score(situation(health = 8.0, enemies = near), balanced).of(Activity.RETREAT).isNotEmpty())
        assertTrue(Plans.score(situation(health = 18.0, enemies = near), balanced).of(Activity.RETREAT).isEmpty())
    }

    @Test
    fun middleOnlyWithBlocksForItsBridge() {
        val middle = Place(Vec3(30.0, 0.0, 0.0), voidWay(30.0, 20))
        val chests = listOf(BlockPos(30, 1, 0))
        assertTrue(Plans.score(situation(blocks = 32, middle = middle, middleChests = chests), balanced)
            .of(Activity.MIDDLE).isNotEmpty())
        assertTrue(Plans.score(situation(blocks = 8, middle = middle, middleChests = chests), balanced)
            .of(Activity.MIDDLE).isEmpty())
    }

    @Test
    fun middleWaitsForADueRefill() {
        val middle = Place(Vec3(30.0, 0.0, 0.0), plainWay(30.0))
        assertTrue(Plans.score(situation(middle = middle, refill = 10), balanced).of(Activity.MIDDLE).isNotEmpty())
        assertTrue(Plans.score(situation(middle = middle, refill = 40), balanced).of(Activity.MIDDLE).isEmpty())
    }

    @Test
    fun voidOnTheWayLowersAHunt() {
        val plain = hunt(situation(), balanced, foe(way = plainWay(20.0)))
        val overVoid = hunt(situation(), balanced, foe(way = voidWay(20.0, 10)))
        assertEquals(0.6 * 10 * WayCost.VOID_COST / WayCost.DISTANCE_COST, plain.score - overVoid.score, 1e-9)
    }

    @Test
    fun outOfBlocksHuntsOnlyWithAPearl() {
        val far = foe(way = voidWay(20.0, 15))
        assertNull(Plans.hunt(situation(blocks = 4), balanced, far))
        assertTrue(hunt(situation(blocks = 4, pearls = 2), balanced, far).pearl)
    }

    @Test
    fun busyEnemiesDrawOpportunists() {
        val opportunist = balanced.copy(opportunism = 1.0)
        val alone = hunt(situation(), opportunist, foe())
        val busy = hunt(situation(), opportunist, foe(busy = true))
        assertEquals(30.0, busy.score - alone.score, 1e-9)
        assertTrue(busy.thirdParty)
    }

    @Test
    fun holdNeedsTwoEnemiesAndBudget() {
        val two = listOf(foe(id = 1, distance = 40.0), foe(id = 2, distance = 50.0))
        assertTrue(Plans.score(situation(enemies = two), balanced).of(Activity.HOLD).isNotEmpty())
        assertTrue(Plans.score(situation(enemies = two.take(1)), balanced).of(Activity.HOLD).isEmpty())
        assertTrue(Plans.score(situation(enemies = two, heldTicks = 600), balanced).of(Activity.HOLD).isEmpty())
    }

    @Test
    fun doomBeatsEverything() {
        val middle = Place(Vec3(40.0, 0.0, 0.0), plainWay(40.0))
        val options = Plans.score(situation(doom = true, middle = middle, ownChests = listOf(BlockPos.ZERO)), balanced)
        assertEquals(Activity.DOOM, options.maxBy { it.score }.activity)
    }

    @Test
    fun commitKeepsACloseCurrentPlan() {
        val current = Plan(Activity.HUNT, 50.0, targetId = 1)
        val other = Plan(Activity.HUNT, 55.0, targetId = 2)
        val calm = balanced.copy(whim = 0.0)
        val picked = Plans.pick(listOf(other, current.copy()), current, calm.whim, Random(1), chestUnderway = false)
        assertEquals(1, picked.targetId)
    }

    @Test
    fun aStartedPlanRunsUntilSomethingClearlyBeatsIt() {
        val holding = Plan(Activity.HOLD, 34.0)
        val hunt = Plan(Activity.HUNT, 52.0, targetId = 1)
        val picked = Plans.pick(listOf(holding.copy(), hunt), holding, 0.0, Random(1), chestUnderway = false)
        assertEquals(Activity.HOLD, picked.activity)
        val clearly = hunt.copy(score = 34.0 + Plans.COMMIT + 1)
        val switched = Plans.pick(listOf(holding.copy(), clearly), holding, 0.0, Random(1), chestUnderway = false)
        assertEquals(Activity.HUNT, switched.activity)
    }

    @Test
    fun chestUnderwayIsNotLeftForAnotherChest() {
        val current = Plan(Activity.LOOT, 60.0)
        val middle = Plan(Activity.MIDDLE, 100.0, point = Vec3(30.0, 0.0, 0.0))
        val hunt = Plan(Activity.HUNT, 100.0, targetId = 3)
        val kept = Plans.pick(listOf(current.copy(), middle), current, 0.0, Random(1), chestUnderway = true)
        assertEquals(Activity.LOOT, kept.activity)
        val left = Plans.pick(listOf(current.copy(), middle, hunt), current, 0.0, Random(1), chestUnderway = true)
        assertEquals(Activity.HUNT, left.activity)
        val free = Plans.pick(listOf(current.copy(), middle), current, 0.0, Random(1), chestUnderway = false)
        assertFalse(free.activity == Activity.LOOT)
    }

    @Test
    fun nothingToDoHolds() {
        assertEquals(Activity.HOLD, Plans.pick(emptyList(), null, 1.0, Random(1), false).activity)
    }

    /**
     * A hunt whose foe dropped out of the options for a moment gave way to holding, nine times.
     */
    @Test
    fun aPlanWithNoOptionLeftGoesOn() {
        val hunt = Plan(Activity.HUNT, -32.75, targetId = 7)
        assertEquals(hunt, Plans.pick(emptyList(), hunt, 1.0, Random(1), false))
    }
}
