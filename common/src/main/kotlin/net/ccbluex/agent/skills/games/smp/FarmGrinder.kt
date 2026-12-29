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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Creeper
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Spawner/mob-grinder Looting sweep loops and hopper-collection shulker bulk packing for sustained SMP farming.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object FarmGrinder {

    /**
     * Monster spawner block id searched around active home centers.
     */
    @JvmField
    public val SPAWNER_BLOCK: Block = Block.of("spawner")

    /**
     * Looting enchantment prioritized when selecting the grinder sweep weapon.
     */
    @JvmField
    public val LOOTING: Enchantment = Enchantment.of("looting")

    internal val GRINDER_DROPS: Set<Item> = setOf(
        Item.of("bone"),
        Item.of("gunpowder"),
        Item.of("rotten_flesh"),
        Item.of("string"),
        Item.of("spider_eye"),
        Item.of("arrow"),
        Items.BLAZE_ROD,
        Items.ENDER_PEARL,
        Items.IRON_INGOT,
        Item.of("gold_nugget"),
    )

    private const val SCAN_CAP = 16
    private const val SCAN_Y = 5
    private const val SWEEP_TICKS_PER_MOB = 24
    private const val MIN_HP = 10f
    private const val MIN_BULK_STACKS = 2

    /**
     * Locates spawner blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbySpawners(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_CAP)
        val maxSqr = range * range
        val found = ArrayList<BlockPos>()
        for (dy in -SCAN_Y..SCAN_Y) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) <= maxSqr && level.getBlockState(pos).`is`(SPAWNER_BLOCK)) {
                        found += pos
                    }
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    /**
     * Inventory slot of the best Looting weapon (preferring highest [LOOTING] level, breaking ties by weapon score),
     * or -1 if unarmed.
     */
    @JvmStatic
    public fun bestLootingWeaponSlot(inventory: Inventory): Int = (0 until Inventory.INVENTORY_SIZE)
        .filter { GearScore.weaponScore(inventory.getItem(it)) > 0.0 }
        .maxWithOrNull(
            compareBy<Int> { inventory.getItem(it).getEnchantmentLevel(LOOTING) }
                .thenBy { GearScore.weaponScore(inventory.getItem(it)) },
        ) ?: -1

    /**
     * Whether a spawner block with nearby hostile targets or a grinder hopper chest is actionable around [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun hasGrinderWork(level: Level, center: BlockPos, range: Double = 16.0): Boolean {
        val spawners = findNearbySpawners(level, center, range)
        if (spawners.isEmpty()) return false
        val hasMobs = spawners.any { spawner -> findGrinderMobs(level, spawner, 8.0).isNotEmpty() }
        return hasMobs || SmpSmelter.findHopperCollectionChests(level, center, range).isNotEmpty()
    }

    /**
     * Runs one spawner kill-chamber sweep (Looting sword kills, hopper-chest drop collection and optional bulk packing
     * into a carried empty shulker box when inventory fills).
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun sweepSpawnerGrinder(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        range: Double = 16.0,
        maxKills: Int = 4,
        packShulkers: Boolean = true,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): GrinderSweepResult {
        val level = agent.body.level
        val spawners = findNearbySpawners(level, center, range)
        if (spawners.isEmpty() || abort.asBoolean) return GrinderSweepResult()
        val killed = sweepMobsNearSpawners(agent, spawners, maxKills.coerceAtLeast(1), abort)
        val chests = SmpSmelter.findHopperCollectionChests(level, center, range)
        var collected = 0
        for (chest in chests) {
            if (abort.asBoolean || freeSlots(agent.body.player.inventory) <= 2) break
            collected += collectGrinderChest(agent, chest, abort)
        }
        var shulkersPacked = 0
        var itemsPacked = 0
        if (packShulkers && !abort.asBoolean && !senses.isCombatTagged) {
            val packed = packBulkGoodsIntoShulker(agent, senses, abort)
            if (packed > 0) {
                shulkersPacked = 1
                itemsPacked = packed
            }
        }
        return GrinderSweepResult(killed, collected, shulkersPacked, itemsPacked)
    }

    /**
     * Pulls bulk commodity and mob-drop stacks from [chest] and packs them into a carried empty shulker box, mining
     * the filled shulker box back into inventory; returns how many items were packed into the shulker box.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun packChestToShulker(
        agent: Agent,
        senses: Senses,
        chest: BlockPos,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        collectGrinderChest(agent, chest, abort)
        return packBulkGoodsIntoShulker(agent, senses, abort, minStacks = 1)
    }

    /**
     * Places a carried empty shulker box on an adjacent open solid cell, loads bulk farm/grinder stacks into it, and
     * mines the filled shulker box back into inventory; returns how many items were packed.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun packBulkGoodsIntoShulker(
        agent: Agent,
        senses: Senses,
        abort: BooleanSupplier = BooleanSupplier { false },
        minStacks: Int = MIN_BULK_STACKS,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        val inv = agent.body.player.inventory
        val shulkerSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            ShulkerPacker.isEmptyShulkerBox(inv.getItem(it))
        } ?: return 0
        val packable = (0 until Inventory.INVENTORY_SIZE).count { isBulkPackable(inv.getItem(it)) }
        if (packable < minStacks.coerceAtLeast(1)) return 0
        val beforeFilled = countFilledShulkers(inv)
        val spot = findAdjacentSolidSpot(agent, senses) ?: return 0
        if (!agent.placeBlock(shulkerSlot, spot)) return 0
        val packed = loadBulkIntoShulker(agent, senses, spot, abort)
        if (!abort.asBoolean) {
            agent.dig(spot, forDrops = false)
            if (countFilledShulkers(inv) <= beforeFilled) {
                agent.goTo(Vec3.atBottomCenterOf(spot), 0.6)
                tickConditional(20) {
                    abort.asBoolean || countFilledShulkers(inv) > beforeFilled
                }
            }
        }
        return packed
    }

    private suspend fun sweepMobsNearSpawners(
        agent: Agent,
        spawners: List<BlockPos>,
        maxKills: Int,
        abort: BooleanSupplier,
    ): Int {
        val player = agent.body.player
        if (player.health < MIN_HP) return 0
        val mobs = spawners
            .flatMap { findGrinderMobs(agent.body.level, it, 8.0) }
            .distinctBy { it.id }
            .sortedBy { it.distanceTo(player) }
            .take(maxKills)
        if (mobs.isEmpty()) return 0
        val slot = bestLootingWeaponSlot(player.inventory)
        var killed = 0
        try {
            if (slot >= 0) {
                val hotbar = agent.body.hold(slot)
                agent.body.selectHotbarSlot(hotbar)
            }
            for (mob in mobs) {
                if (abort.asBoolean || !player.isAlive || player.health < MIN_HP) break
                if (killGrinderMob(agent, mob, abort)) killed++
            }
        } finally {
            agent.body.releaseHotbarSlot()
        }
        return killed
    }

    private suspend fun killGrinderMob(agent: Agent, mob: LivingEntity, abort: BooleanSupplier): Boolean {
        val player = agent.body.player
        for (tick in 0 until SWEEP_TICKS_PER_MOB) {
            if (abort.asBoolean || !player.isAlive || player.health < MIN_HP || !mob.isAlive) break
            if (mob.distanceTo(player) > 3.2 || !agent.navigator.canHit(mob)) {
                agent.walkTo(mob.position(), 2.0)
            } else {
                val aim = ViewRotation.fromVector(mob.eyePosition.subtract(player.eyePosition))
                agent.body.look(aim, LookPurpose.AIM)
                val ready = agent.body.isCombat1_8 || agent.body.attackStrength >= 0.9f
                if (ready && agent.navigator.canHit(mob)) {
                    agent.body.attack(mob)
                    agent.body.swing(InteractionHand.MAIN_HAND)
                }
            }
            waitTicks(1)
        }
        return !mob.isAlive
    }

    private suspend fun collectGrinderChest(agent: Agent, chest: BlockPos, abort: BooleanSupplier): Int {
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var collected = 0
        try {
            val slots = menu.slots.filter { !it.isPlayerInventory && isBulkPackable(it.item) }
            for (slot in slots) {
                if (abort.asBoolean || agent.body.containerMenu !== menu) break
                if (freeSlots(agent.body.player.inventory) <= 1) break
                val item = slot.item.item
                val before = agent.body.player.inventory.countItem(item)
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                collected += (agent.body.player.inventory.countItem(item) - before).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return collected
    }

    private suspend fun loadBulkIntoShulker(
        agent: Agent,
        senses: Senses,
        spot: BlockPos,
        abort: BooleanSupplier,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(spot) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var packed = 0
        val inv = agent.body.player.inventory
        try {
            val targets = menu.slots.filter { slot ->
                slot.isPlayerInventory && slot.containerSlot < Inventory.INVENTORY_SIZE && isBulkPackable(slot.item)
            }
            for (slot in targets) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                if (menu.slots.none { !it.isPlayerInventory && it.item.isEmpty }) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = inv.getItem(slot.containerSlot).count
                packed += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return packed
    }

    private fun findGrinderMobs(level: Level, spawner: BlockPos, radius: Double): List<LivingEntity> {
        val box = AABB(spawner).inflate(radius, 4.0, radius)
        return level.getEntitiesOfClass(LivingEntity::class.java, box) { entity ->
            entity is Enemy && entity !is Creeper && entity.isAlive
        }
    }

    private fun isBulkPackable(stack: ItemStack): Boolean =
        !stack.isEmpty && !ShulkerPacker.isShulkerBox(stack) &&
            (stack.item in GRINDER_DROPS || stack.item in COMMODITIES)

    private fun freeSlots(inv: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).count { inv.getItem(it).isEmpty }

    private fun countFilledShulkers(inv: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).count { ShulkerPacker.isFilledShulkerBox(inv.getItem(it)) }

    private fun findAdjacentSolidSpot(agent: Agent, senses: Senses): BlockPos? {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        for (dir in Direction.Plane.HORIZONTAL) {
            val spot = feet.relative(dir)
            val below = spot.below()
            if (senses.canModify(spot) &&
                level.getBlockState(spot).canBeReplaced() &&
                level.getBlockState(spot.above()).canBeReplaced() &&
                level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
            ) {
                return spot
            }
        }
        return null
    }
}
