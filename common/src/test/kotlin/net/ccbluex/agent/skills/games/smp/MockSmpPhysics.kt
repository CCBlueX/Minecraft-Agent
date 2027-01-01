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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.BlockItem
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.TrapDoorBlock as McTrapDoorBlock

/**
 * Movement physics, terrain builder, block breaking/placing and pearl throwing helpers for [MockSmpServer].
 *
 * @agent gemini-4-neon
 */
internal fun MockSmpServer.applyMovementPhysics(input: Input) {
    if (round4.handleElytraPhysics(input)) return
    val (nx, ny, nz) = stepHorizontal(input)
    val finalY = if (world.getBlockState(BlockPos.containing(nx, ny - 0.05, nz)).isAir) ny - 1.0 else ny
    mcPlayer.snapTo(nx, finalY, nz, mcPlayer.yRot, mcPlayer.xRot)
    mcPlayer.setOnGround(!world.getBlockState(BlockPos.containing(nx, finalY - 0.05, nz)).isAir)
}

private fun MockSmpServer.stepHorizontal(input: Input): Triple<Double, Double, Double> {
    val forward = axisDelta(input.forward, input.backward)
    val strafe = axisDelta(input.left, input.right)
    if (forward == 0.0 && strafe == 0.0) return Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
    val speed = when {
        input.sprint -> 0.28
        input.shift -> 0.08
        else -> 0.22
    }
    val rad = Math.toRadians(mcPlayer.yRot.toDouble())
    val dx = -sin(rad) * forward + cos(rad) * strafe
    val dz = cos(rad) * forward + sin(rad) * strafe
    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)
    val nx = mcPlayer.x + dx / len * speed
    val nz = mcPlayer.z + dz / len * speed
    return when {
        isPassable(nx, mcPlayer.y, nz) -> Triple(nx, mcPlayer.y, nz)
        isPassable(nx, mcPlayer.y + 1.0, nz) -> Triple(nx, mcPlayer.y + 1.0, nz)
        else -> Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
    }
}

private fun axisDelta(positive: Boolean, negative: Boolean): Double =
    (if (positive) 1.0 else 0.0) - (if (negative) 1.0 else 0.0)

private fun MockSmpServer.isPassable(x: Double, y: Double, z: Double): Boolean {
    val feet = BlockPos.containing(x, y, z)
    val head = BlockPos.containing(x, y + 1.0, z)
    return world.getBlockState(feet).getCollisionShape(level.toAgent(), feet).isEmpty &&
        world.getBlockState(head).getCollisionShape(level.toAgent(), head).isEmpty
}

internal fun MockSmpServer.breakBlockAt(pos: BlockPos): Boolean {
    if (!senses.canModify(pos)) return false
    val state = world.getBlockState(pos)
    if (state.isAir) return true
    val blockId = state.block.id
    world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
    var broken = 1
    if (blockId == "minecraft:bamboo" || blockId == "minecraft:sugar_cane" || blockId == "minecraft:cactus") {
        var aboveY = pos.y + 1
        while (world.getBlockState(BlockPos(pos.x, aboveY, pos.z)).block.id == blockId) {
            world.set(pos.x, aboveY, pos.z, Blocks.AIR.defaultBlockState())
            broken++
            aboveY++
        }
    }
    when {
        blockId.endsWith("shulker_box") -> round3.handleShulkerBroken(pos)
        blockId == "minecraft:bamboo" -> giveItem(Items.BAMBOO, maxOf(2, broken))
        blockId == "minecraft:sugar_cane" -> giveItem(Items.SUGAR_CANE, maxOf(2, broken))
        blockId == "minecraft:cactus" -> giveItem(Items.CACTUS, maxOf(1, broken))
        blockId == "minecraft:wheat" -> giveItem(Items.WHEAT, 2)
        blockId == "minecraft:dirt" || blockId == "minecraft:grass_block" || blockId == "minecraft:stone" ->
            giveItem(Items.COBBLESTONE, 1)
        blockId == "minecraft:player_head" ->
            graveLoot.remove(pos)?.forEach { if (!it.isEmpty) mcPlayer.inventory.add(it) }
        else -> if (!round10.handleNetherWartDrop(blockId)) round7.handleExtraBlockDrop(blockId)
    }
    return true
}

internal fun MockSmpServer.handleUseBlock(hit: BlockHitResult): Boolean {
    val state = world.getBlockState(hit.blockPos)
    if (handleUseStation(hit.blockPos, state)) return true
    if (StasisRescue.isStasisTrapdoor(state)) {
        toggleStasisTrapdoor(hit.blockPos, state)
        return true
    }
    if (round3.isShulkerAt(hit.blockPos)) {
        menus.openShulkerContainer(hit.blockPos)
        return true
    }
    if (state.`is`(Blocks.CHEST) || state.block.id == "minecraft:player_head") {
        menus.openWorldContainer(hit.blockPos, isChest = state.`is`(Blocks.CHEST))
        return true
    }
    val held = mcPlayer.inventory.getItem(mcPlayer.inventory.selectedSlot)
    val blockItem = held.item as? BlockItem ?: return false
    val placePos = hit.blockPos.relative(hit.direction)
    if (!senses.canModify(placePos) || !world.getBlockState(placePos).canBeReplaced()) return false
    world.set(placePos.x, placePos.y, placePos.z, blockItem.block.defaultBlockState())
    if (held.item.toAgent().id.endsWith("shulker_box")) round3.handleShulkerPlaced(placePos, held)
    held.shrink(1)
    if (blockItem.block == McBlocks.CHEST) chests[placePos] = Array(27) { McItemStack.EMPTY }
    return true
}

private fun MockSmpServer.handleUseStation(pos: BlockPos, state: BlockState): Boolean {
    when {
        state.`is`(Blocks.CRAFTING_TABLE) -> menus.openCraftingMenu()
        state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE) || state.block.id == "minecraft:blast_furnace" -> {
            val fast = state.`is`(Blocks.SMOKER) || state.block.id == "minecraft:blast_furnace"
            menus.openFurnaceMenu(isSmoker = fast, pos = pos)
        }
        state.`is`(SmpBrewing.BREWING_STAND_BLOCK) -> menus.openBrewingMenu()
        state.block in AnvilUpgrade.ANVIL_BLOCKS -> menus.openAnvilMenu()
        state.`is`(SmithingUpgrade.SMITHING_TABLE_BLOCK) -> menus.openSmithingMenu()
        state.`is`(EnchantingLoop.ENCHANTING_TABLE_BLOCK) -> menus.openEnchantingMenu()
        state.`is`(GrindstoneLoop.GRINDSTONE_BLOCK) -> menus.openGrindstoneMenu()
        else -> return false
    }
    return true
}

private fun MockSmpServer.toggleStasisTrapdoor(pos: BlockPos, state: BlockState) {
    val wasOpen = state.getOptionalValue(BlockStateProperties.OPEN) ?: false
    world.set(
        pos.x,
        pos.y,
        pos.z,
        McBlocks.OAK_TRAPDOOR.defaultBlockState().setValue(McTrapDoorBlock.OPEN, !wasOpen),
    )
    round12.onTrapdoorToggled(pos, nowOpen = !wasOpen)
}

internal fun MockSmpServer.handleUseItem(): Boolean {
    if (round3.handleUseBucketOrSplash()) return true
    if (round7.handleXpBottleUse()) return true
    if (round10.handleGlassBottleFill()) return true
    val held = mcPlayer.inventory.getItem(mcPlayer.inventory.selectedSlot)
    if (held.item != Items.ENDER_PEARL.toMinecraft()) return false
    held.shrink(1)
    pearlsThrown++
    val rad = Math.toRadians(mcPlayer.yRot.toDouble())
    val nx = mcPlayer.x - sin(rad) * 14.0
    val nz = mcPlayer.z + cos(rad) * 14.0
    val rawY = level.toAgent().getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, nx.toInt(), nz.toInt()).toDouble()
    val (tx, ty, tz) = round7.adjustPearlLanding(nx, nz, rawY)
    mcPlayer.snapTo(tx, ty, tz, mcPlayer.yRot, mcPlayer.xRot)
    mcPlayer.setOnGround(true)
    return true
}

internal fun buildMockSmpTerrain(wild: BlockPos, evac: BlockPos): TestWorld {
    val dirt = McBlocks.DIRT.defaultBlockState()
    val stone = McBlocks.STONE.defaultBlockState()
    return TestWorld()
        .fill(-20, -4, -20, 20, 0, 20, stone)
        .fill(wild.x - 40, wild.y - 6, wild.z - 40, wild.x + 40, wild.y - 1, wild.z + 40, dirt)
        .fill(wild.x - 40, wild.y - 7, wild.z - 40, wild.x + 40, wild.y - 7, wild.z + 40, stone)
        .fill(evac.x - 40, evac.y - 6, evac.z - 40, evac.x + 40, evac.y - 1, evac.z + 40, dirt)
        .fill(evac.x - 40, evac.y - 7, evac.z - 40, evac.x + 40, evac.y - 7, evac.z + 40, stone)
}

private val BLOCKED_COMBAT_PREFIXES = listOf(
    "/rtp", "/home", "/sethome", "/sell", "/shop", "/orders", "/ah", "/ec", "/withdraw", "/graves",
)

internal fun MockSmpServer.dispatchCommand(raw: String) {
    val cmd = raw.trim()
    commandLog += cmd
    if (combatTagTicks > 0 && BLOCKED_COMBAT_PREFIXES.any(cmd::startsWith)) {
        combatTagViolations++
        return
    }
    when {
        cmd == "/rtp" -> menus.openRtpDimensionMenu()
        cmd.startsWith("/sethome") -> handleSetHome()
        cmd.startsWith("/home") -> serverHome?.let { startWarmup(Vec3.atBottomCenterOf(it)) }
        cmd == "/sell" -> menus.openSellMenu()
        cmd == "/shop" -> menus.openShopMenu()
        cmd == "/ah manage" -> menus.openAuctionManageMenu()
        cmd.startsWith("/ah sell ") -> handleAuctionSell(cmd.removePrefix("/ah sell ").trim())
        cmd == "/ah" -> menus.openAuctionMenu()
        cmd.startsWith("/order create ") -> round4.handlePostOrder(cmd.removePrefix("/order create "))
        cmd == "/orders claim" -> menus.openOrdersClaimMenu()
        cmd == "/orders" -> menus.openOrdersMenu()
        cmd == "/ec" -> menus.openEnderChestMenu()
        cmd == "/graves" -> menus.openGravesMenu()
        cmd.startsWith("/withdraw") -> handleWithdrawHeart()
        cmd.startsWith("/tc ") -> round4.handleTeamChat(cmd.removePrefix("/tc "))
        cmd == "/tpaccept" || cmd == "/tpdeny" -> Unit
    }
}

private fun MockSmpServer.handleSetHome() {
    val feet = mcPlayer.blockPosition().toAgent()
    if (serverHome != null && !awaitingSetHomeConfirm) {
        awaitingSetHomeConfirm = true
        return
    }
    awaitingSetHomeConfirm = false
    setHomeConfirmCount++
    serverHome = feet
}

private fun MockSmpServer.handleAuctionSell(priceArg: String) {
    val price = priceArg.toDoubleOrNull() ?: return
    if (price <= 0.0) return
    if (round4.handleAuctionSell(price)) return
    val slot = mcPlayer.inventory.selectedSlot
    val stack = mcPlayer.inventory.getItem(slot)
    if (stack.isEmpty) return
    val item = stack.item.toAgent()
    mcPlayer.inventory.setItem(slot, McItemStack.EMPTY)
    auctionSalesLog += item to price
    val net = price * (1.0 - auctionTaxRate)
    balance += net
    totalEarned += net
    auctionRevenue += net
    round3.emitMessage("§aBuyer bought your auction for $${"%.2f".format(net)}!")
}

private fun MockSmpServer.handleWithdrawHeart() {
    val current = hearts ?: return
    if (current <= 1) return
    hearts = current - 1
    giveItem(Items.EMERALD, 1, "§cHeart")
}
