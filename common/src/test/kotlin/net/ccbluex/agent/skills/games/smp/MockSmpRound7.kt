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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.LivingEntity as McLivingEntity
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.entity.monster.skeleton.Skeleton as McSkeleton
import net.minecraft.world.entity.monster.zombie.Zombie as McZombie
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Round 7 mock-server extensions: self-posted raw-input order escrow/fill/claim menus, Nether ore / End chorus /
 * blaze drops, End void-fall damage simulation and 1.8 combat mode toggle.
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound7(private val server: MockSmpServer) {

    data class PendingPostedOrder(
        val item: Item,
        val quantity: Int,
        val unitPrice: Double,
        val postedAtTick: Int,
        var filled: Boolean = false,
    )

    var postedOrderFillDelayTicks: Int = 6
    var autoFillPostedOrders: Boolean = false
    var simulateVoidDeath: Boolean = false
    var isCombat1_8: Boolean = false

    val postedOrders = ArrayList<PendingPostedOrder>()
    val claimableStacks = ArrayList<McItemStack>()
    var voidDeaths: Int = 0
    var blazesKilled: Int = 0
    var grinderMobsKilled: Int = 0
    var xpBottlesUsed: Int = 0
    var maxLockedCapital: Double = 0.0
    var peakEquity: Double = 0.0

    fun recordPostedOrder(rawArgs: String) {
        val parts = rawArgs.trim().split(Regex("""\s+"""))
        if (parts.size < 3) return
        val item = Item.of(parts[0])
        val qty = parts[1].toIntOrNull() ?: return
        val unitPrice = parts[2].toDoubleOrNull() ?: return
        if (qty <= 0 || unitPrice <= 0.0) return
        val escrow = qty * unitPrice
        if (!autoFillPostedOrders) return
        if (server.balance < escrow) return
        server.balance -= escrow
        server.flipSpent += escrow
        postedOrders += PendingPostedOrder(item, qty, unitPrice, server.ticksElapsed)
    }

    fun tick() {
        trackExposure()
        tickPostedOrders()
        tickVoidDeath()
    }

    fun populateClaimMenu(slots: Array<McItemStack>) {
        claimableStacks.take(27).forEachIndexed { idx, stack -> slots[idx] = stack.copy() }
    }

    fun consumeClaimedStack(stack: McItemStack) {
        val idx = claimableStacks.indexOfFirst { it.item == stack.item && it.count == stack.count }
        if (idx >= 0) claimableStacks.removeAt(idx)
    }

    fun handleExtraBlockDrop(blockId: String): Boolean = when (blockId) {
        "minecraft:nether_quartz_ore" -> {
            server.giveItem(Item.of("quartz"), 2)
            true
        }
        "minecraft:nether_gold_ore" -> {
            server.giveItem(Item.of("gold_nugget"), 4)
            true
        }
        "minecraft:chorus_flower" -> {
            server.giveItem(Items.CHORUS_FRUIT, 2)
            true
        }
        "minecraft:chorus_plant" -> {
            server.giveItem(Items.CHORUS_FRUIT, 1)
            true
        }
        else -> false
    }

    fun handleXpBottleUse(): Boolean {
        val held = server.mcPlayer.inventory.getItem(server.mcPlayer.inventory.selectedSlot)
        if (held.item.toAgent() != ArmorMaintenance.EXPERIENCE_BOTTLE) return false
        held.shrink(1)
        xpBottlesUsed++
        val slots = listOf(
            McEquipmentSlot.HEAD,
            McEquipmentSlot.CHEST,
            McEquipmentSlot.LEGS,
            McEquipmentSlot.FEET,
        )
        val damaged = slots
            .map { server.mcPlayer.getItemBySlot(it) }
            .filter { !it.isEmpty && it.damageValue > 0 && ArmorMaintenance.hasMending(it.toAgent()) }
            .maxByOrNull { it.damageValue }
        if (damaged != null) {
            damaged.damageValue = (damaged.damageValue - 16).coerceAtLeast(0)
        }
        return true
    }

    fun handleEntityAttack(target: Entity): Boolean {
        val mob = server.level.getEntity(target.id) as? McLivingEntity ?: return false
        if (mob !is McBlaze && mob !is McSkeleton && mob !is McZombie) return false
        if (!mob.isAlive) return true
        val held = server.mcPlayer.inventory.getItem(server.mcPlayer.inventory.selectedSlot).toAgent()
        val looting = held.getEnchantmentLevel(FarmGrinder.LOOTING)
        mob.health = (mob.health - 10f).coerceAtLeast(0f)
        if (mob.health <= 0f) {
            mob.discard()
            when (mob) {
                is McBlaze -> {
                    blazesKilled++
                    server.giveItem(Items.BLAZE_ROD, 2 + looting)
                }
                is McSkeleton -> {
                    grinderMobsKilled++
                    server.giveItem(Item.of("bone"), 2 + looting)
                }
                is McZombie -> {
                    grinderMobsKilled++
                    server.giveItem(Item.of("rotten_flesh"), 2 + looting)
                }
            }
        }
        return true
    }

    fun adjustPearlLanding(nx: Double, nz: Double, fallbackY: Double): Triple<Double, Double, Double> {
        val candidate = BlockPos.containing(nx, fallbackY, nz)
        if (!PortalSafety.isOverVoid(server.agent.body.level, candidate)) {
            return Triple(nx, fallbackY, nz)
        }
        val home = server.serverHome
        if (home != null && !PortalSafety.isOverVoid(server.agent.body.level, home)) {
            return Triple(home.x + 0.5, home.y.toDouble(), home.z + 0.5)
        }
        return Triple(nx, fallbackY, nz)
    }

    private fun tickPostedOrders() {
        if (!autoFillPostedOrders || postedOrders.isEmpty()) return
        for (order in postedOrders.toList()) {
            if (order.filled || server.ticksElapsed - order.postedAtTick < postedOrderFillDelayTicks) continue
            order.filled = true
            postedOrders.remove(order)
            claimableStacks += McItemStack(order.item.toMinecraft(), order.quantity)
            val name = order.item.id.substringAfter(':')
            server.round3.emitMessage("§aYour buy order for ${order.quantity} $name was filled! Claim your items.")
        }
    }

    private fun tickVoidDeath() {
        if (!simulateVoidDeath) return
        val y = server.mcPlayer.y
        if (y <= -10.0) {
            voidDeaths++
            server.simulateDeath()
            val respawn = server.serverHome ?: BlockPos(300, 10, 300)
            server.mcPlayer.snapTo(respawn.x + 0.5, respawn.y.toDouble(), respawn.z + 0.5, 0f, 0f)
            server.mcPlayer.setOnGround(true)
        }
    }

    private fun trackExposure() {
        val locked = server.round4.ownAuctions.sumOf { it.price } +
            postedOrders.sumOf { it.quantity * it.unitPrice }
        if (locked > maxLockedCapital) maxLockedCapital = locked
        val equity = server.balance + locked
        if (equity > peakEquity) peakEquity = equity
    }
}

internal fun r7Ah(id: String, item: Item, count: Int, price: Double, seller: String): Listing =
    Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

internal fun r7Options(
    exposure: ExposureLimits = ExposureLimits(),
    reserve: Double = 200.0,
    maxPosted: Int = 2,
    minStash: Int = 4,
): Options = Options(
    economy = EconomyOptions(
        reserveBalance = reserve,
        minFlipProfit = 25.0,
        shopMenu = MenuSpec(pageDelayTicks = 1),
        orderMenu = MenuSpec(pageDelayTicks = 1),
        sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
        live = LiveMarketOptions(
            scanIntervalTicks = 0,
            auctionCooldownTicks = 4,
            auction = AuctionOptions(maxPostedOrders = maxPosted),
            exposure = exposure,
        ),
    ),
    stash = StashOptions(minStashItems = minStash),
    farm = FarmOptions(dryKelp = false),
)
