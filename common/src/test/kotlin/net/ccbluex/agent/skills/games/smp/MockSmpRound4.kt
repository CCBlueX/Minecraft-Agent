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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.ItemLore
import kotlin.math.cos
import kotlin.math.sin
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Shared world, level and chest backing store allowing multiple [MockSmpServer] bots to co-exist in one SMP world.
 *
 * @agent gemini-4-neon
 */
internal data class SharedWorldEnv(
    val world: TestWorld,
    val level: TestLevel,
    val chests: HashMap<BlockPos, Array<McItemStack>>,
    val playerName: String = "Bot",
)

/**
 * Round 4 mock-server extensions: active `/ah` slot lifecycle with buyer matching and `/ah manage` reclamation,
 * `/order create` and `/tc` dispatch, shield-disable combat tracking and elytra + firework rocket flight physics.
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound4(private val server: MockSmpServer) {

    data class OwnAuction(
        val id: String,
        val item: Item,
        val quantity: Int,
        val price: Double,
        val listedAtTick: Int,
        var expired: Boolean = false,
    )

    var instantAuctionSell: Boolean = true
    var ownAuctionBuyDelayTicks: Int = 8
    val ownAuctionItemDelays = HashMap<Item, Int>()
    var onTeamChat: ((String) -> Unit)? = null

    val ownAuctions = ArrayList<OwnAuction>()
    val postedOrdersLog = ArrayList<String>()
    val teamChatLog = ArrayList<String>()
    val attackWeaponsLog = ArrayList<Item>()

    var shieldsBrokenCount = 0
    var followUpSwordHits = 0
    var rocketsFired = 0
    var blastBlocksPlaced = 0
    private var nextOwnId = 1

    fun handleAuctionSell(price: Double): Boolean {
        if (instantAuctionSell) return false
        val slot = server.mcPlayer.inventory.selectedSlot
        val stack = server.mcPlayer.inventory.getItem(slot)
        if (stack.isEmpty) return true
        val item = stack.item.toAgent()
        val qty = stack.count
        server.mcPlayer.inventory.setItem(slot, McItemStack.EMPTY)
        val id = "own-${nextOwnId++}"
        ownAuctions += OwnAuction(id, item, qty, price, server.ticksElapsed)
        server.listings += Listing(
            id = id,
            stack = stack.copy().toAgent(),
            price = price,
            source = ListingSource.AUCTION,
            seller = server.playerName,
        )
        return true
    }

    fun tickAuctions() {
        if (instantAuctionSell || ownAuctions.isEmpty()) return
        for (own in ownAuctions.toList()) {
            val delay = ownAuctionItemDelays[own.item] ?: ownAuctionBuyDelayTicks
            if (own.expired || server.ticksElapsed - own.listedAtTick < delay) continue
            val ownUnit = own.price / own.quantity.coerceAtLeast(1)
            val cheapestRival = server.listings
                .asSequence()
                .filter {
                    it.source == ListingSource.AUCTION && it.stack.item == own.item &&
                        !it.seller.equals(server.playerName, ignoreCase = true)
                }
                .minOfOrNull { it.price / it.stack.count.coerceAtLeast(1) }
            if (cheapestRival != null && cheapestRival <= ownUnit) continue
            ownAuctions.remove(own)
            server.listings.removeAll { it.id == own.id }
            val net = own.price * (1.0 - server.auctionTaxRate)
            server.balance += net
            server.totalEarned += net
            server.auctionRevenue += net
            server.auctionSalesLog += own.item to own.price
            server.round3.emitMessage("§aBuyer bought your auction for $${"%.2f".format(net)}!")
        }
    }

    fun populateManageMenu(slots: Array<McItemStack>) {
        ownAuctions.take(18).forEachIndexed { idx, own ->
            val stack = McItemStack(own.item.toMinecraft(), own.quantity)
            val status = if (own.expired) "§cExpired - Click to claim" else "§eActive - Click to cancel"
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("§b${own.id}"))
            stack.set(DataComponents.LORE, ItemLore(listOf(Component.literal(status))))
            slots[idx] = stack
        }
    }

    fun reclaimOwnAuction(clicked: McItemStack): Boolean {
        if (clicked.isEmpty) return false
        val item = clicked.item.toAgent()
        val own = ownAuctions.firstOrNull { it.item == item } ?: return false
        ownAuctions.remove(own)
        server.listings.removeAll { it.id == own.id }
        server.mcPlayer.inventory.add(McItemStack(own.item.toMinecraft(), own.quantity))
        server.currentMenu = null
        return true
    }

    fun handlePostOrder(args: String) {
        postedOrdersLog += args.trim()
        server.round7.recordPostedOrder(args)
    }

    fun handleTeamChat(message: String) {
        val clean = message.trim()
        teamChatLog += clean
        onTeamChat?.invoke(clean)
    }

    fun handleAttack(target: Entity) {
        val held = server.mcPlayer.inventory.getItem(server.mcPlayer.inventory.selectedSlot).toAgent()
        attackWeaponsLog += held.item
        if (server.round7.handleEntityAttack(target)) return
        if (target !is Player) return
        val mcEnemy = server.level.players().firstOrNull { it.scoreboardName == target.scoreboardName } ?: return
        val enemyBlocking = mcEnemy.isBlocking ||
            (mcEnemy.isUsingItem && mcEnemy.useItem.item.toAgent() == Items.SHIELD)
        if (enemyBlocking) {
            if (held.`is`(ItemTags.AXES)) {
                mcEnemy.stopUsingItem()
                shieldsBrokenCount++
            }
            return
        }
        if (held.`is`(ItemTags.SWORDS) || held.`is`(Items.MACE)) {
            followUpSwordHits++
            mcEnemy.health = (mcEnemy.health - 7f).coerceAtLeast(1f)
        }
    }

    fun handleElytraPhysics(input: Input): Boolean {
        val player = server.mcPlayer
        if (player.getItemBySlot(McEquipmentSlot.CHEST).item.toAgent() != Items.ELYTRA) return false
        return when {
            player.isFallFlying && !player.onGround() -> {
                val rad = Math.toRadians(player.yRot.toDouble())
                val nx = player.x - sin(rad) * 0.8
                val nz = player.z + cos(rad) * 0.8
                val groundBelow = !server.world.getBlockState(BlockPos.containing(nx, 9.0, nz)).isAir
                val rawNy = player.y - 0.35
                val ny = if (groundBelow) rawNy.coerceAtLeast(10.0) else rawNy
                player.snapTo(nx, ny, nz, player.yRot, player.xRot)
                if (groundBelow && ny <= 10.05) {
                    player.setOnGround(true)
                    player.stopFallFlying()
                }
                true
            }
            input.jump && player.onGround() -> {
                player.snapTo(player.x, player.y + 1.3, player.z, player.yRot, player.xRot)
                player.setOnGround(false)
                true
            }
            input.jump && !player.onGround() -> {
                player.startFallFlying()
                true
            }
            else -> false
        }
    }

    fun handleFireworkRocket(hand: InteractionHand): Boolean {
        val player = server.mcPlayer
        if (!player.isFallFlying) return false
        val slot = if (hand == InteractionHand.OFF_HAND) Inventory.SLOT_OFFHAND else player.inventory.selectedSlot
        val stack = player.inventory.getItem(slot)
        if (stack.item.toAgent() != Items.FIREWORK_ROCKET) return false
        stack.shrink(1)
        rocketsFired++
        val rad = Math.toRadians(player.yRot.toDouble())
        val nx = player.x - sin(rad) * 16.0
        val nz = player.z + cos(rad) * 16.0
        val ny = (player.y + 2.5).coerceAtMost(40.0)
        player.snapTo(nx, ny, nz, player.yRot, player.xRot)
        return true
    }

    fun isWearingElytra(): Boolean =
        server.agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
}
