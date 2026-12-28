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

package net.ccbluex.agent.skills.speedrun

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockKind as AgentBlockKind
import net.ccbluex.agent.world.block.BlockStateProperties as AgentBlockStateProperties
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.block.Fluid as AgentFluid
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndPortalFrameBlock
import net.minecraft.world.level.block.state.properties.BedPart

/**
 * Simulated [AgentBody] driving player interactions, buckets, containers, and combat inside [SpeedrunHarness].
 *
 * @agent gemini-4-neon
 */
internal class HarnessBody(private val harness: SpeedrunHarness) : AgentBody {
    override val level: Level get() = harness.levelView
    override val player: Player = harness.mcPlayer.toAgent()
    override val sentRotation: ViewRotation get() = ViewRotation(harness.mcPlayer.yRot, harness.mcPlayer.xRot)
    override var safeWalk: Boolean = false
    override val latencyMillis: Int = 0
    override val traits: BodyTraits = BodyTraits(exactSimulation = false)
    override val isFlying: Boolean = false
    override val teleporter: Teleporter? = null
    override var isUsingItem: Boolean = false
        private set
    override val attackStrength: Float = 1.0f
    override val minAttackReach: Double = 0.0
    override val maxAttackReach: Double = 3.5
    override val isCombat1_8: Boolean = false
    override val containerMenu: ContainerMenu?
        get() = harness.openChestPos?.let { pos -> harness.chests[pos]?.let(::FakeChestMenu) }
    var lastInput: Input = Input.EMPTY

    override fun press(input: Input, exact: Boolean) {
        lastInput = input
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        harness.mcPlayer.yRot = rotation.yRot
        harness.mcPlayer.xRot = rotation.xRot
    }

    override fun selectHotbarSlot(slot: Int) {
        if (slot in 0..8) harness.mcPlayer.inventory.selectedSlot = slot
    }

    override fun releaseHotbarSlot() = Unit

    override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
        harness.beginOrContinueDig(pos)
        return true
    }

    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        harness.beginOrContinueDig(pos)
        return true
    }

    override fun stopDestroy() {
        harness.stopDig()
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        if (hit.blockPos in harness.chests) {
            harness.openChestPos = hit.blockPos.immutable()
            return true
        }
        val clicked = harness.world.getBlockState(hit.blockPos)
        if (clicked.`is`(AgentBlockKind.BED) && harness.currentDimension != Level.OVERWORLD) {
            harness.entities.handleBedExplosion(hit.blockPos)
            return true
        }
        val stack = harness.mcPlayer.mainHandItem
        if (stack.isEmpty) return false
        return when {
            stack.`is`(Items.FLINT_AND_STEEL) || stack.`is`(Items.FIRE_CHARGE) -> {
                val lit = tryIgniteHarnessPortal(harness.world, hit.blockPos)
                if (lit && stack.`is`(Items.FIRE_CHARGE)) stack.shrink(1)
                lit
            }
            stack.`is`(Items.ENDER_EYE) && clicked.`is`(AgentBlocks.END_PORTAL_FRAME) -> {
                placeEyeInFrame(stack, hit.blockPos, clicked.getOptionalValue(AgentBlockStateProperties.EYE) == true)
            }
            stack.item is BlockItem -> placeBlockItem(stack, hit.blockPos.relative(hit.direction))
            else -> false
        }
    }

    private fun placeEyeInFrame(stack: ItemStack, pos: BlockPos, hasEye: Boolean): Boolean {
        if (hasEye) return false
        val updated = harness.world.getBlockState(pos).toMinecraft().setValue(EndPortalFrameBlock.HAS_EYE, true)
        harness.world.set(pos.x, pos.y, pos.z, updated)
        stack.shrink(1)
        tryActivateHarnessEndPortal(harness.world, pos)
        return true
    }

    private fun placeBlockItem(stack: ItemStack, target: BlockPos): Boolean {
        if (!harness.world.getBlockState(target).canBeReplaced()) return false
        val block = (stack.item as BlockItem).block
        if (block is BedBlock) {
            val facing = Direction.fromYRot(harness.mcPlayer.yRot.toDouble())
            val head = target.relative(facing)
            val footState = block.defaultBlockState()
                .setValue(BedBlock.FACING, facing.toMinecraft())
                .setValue(BedBlock.PART, BedPart.FOOT)
            val headState = block.defaultBlockState()
                .setValue(BedBlock.FACING, facing.toMinecraft())
                .setValue(BedBlock.PART, BedPart.HEAD)
            harness.world.set(target.x, target.y, target.z, footState)
            harness.world.set(head.x, head.y, head.z, headState)
            stack.shrink(1)
            return true
        }
        harness.setWorldBlock(target.x, target.y, target.z, block.defaultBlockState())
        stack.shrink(1)
        return true
    }

    override fun useItem(hand: InteractionHand): Boolean {
        val stack = harness.mcPlayer.mainHandItem
        if (stack.isEmpty) return false
        val eye = player.eyePosition
        val end = eye.add(sentRotation.viewVector.scale(player.blockInteractionRange()))
        return when {
            stack.`is`(Items.BUCKET) -> scoopBucket(eye, end)
            stack.`is`(Items.WATER_BUCKET) -> emptyWaterBucket(eye, end)
            stack.`is`(Items.LAVA_BUCKET) -> emptyLavaBucket(eye, end)
            stack.`is`(Items.ENDER_EYE) -> harness.entities.spawnEnderEye(stack)
            stack.`is`(Items.ENDER_PEARL) -> harness.entities.launchProjectile(
                stack = stack,
                speed = 1.5,
                gravity = 0.03,
                damage = 0f,
                isPearl = true,
            )
            stack.`is`(Items.SNOWBALL) || stack.`is`(Items.EGG) ->
                harness.entities.launchProjectile(stack, 1.5, 0.03, 3f)
            else -> false
        }
    }

    private fun scoopBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(
            ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY),
        )
        if (hit.type != HitResult.Type.BLOCK) return false
        val fluid = harness.world.getBlockState(hit.blockPos).fluidState
        if (!fluid.isSource) return false
        val filled = when (fluid.type) {
            AgentFluid.WATER -> Items.WATER_BUCKET
            AgentFluid.LAVA -> Items.LAVA_BUCKET
            else -> return false
        }
        harness.world.set(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z, Blocks.AIR.defaultBlockState())
        if (filled === Items.WATER_BUCKET) clearHarnessWaterFlow(harness.world, hit.blockPos)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(filled, 1))
        return true
    }

    private fun emptyWaterBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
        if (hit.type != HitResult.Type.BLOCK) return false
        val target = hit.blockPos.relative(hit.direction)
        harness.world.set(target.x, target.y, target.z, Blocks.WATER.defaultBlockState())
        convertHarnessAdjacentLava(harness.world, target)
        spreadHarnessWater(harness.world, target)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
        return true
    }

    private fun emptyLavaBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
        if (hit.type != HitResult.Type.BLOCK) return false
        val target = hit.blockPos.relative(hit.direction)
        placeHarnessLava(harness.world, target)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
        return true
    }

    override fun interact(entity: Entity, hand: InteractionHand): Boolean = harness.entities.interact(entity)

    override fun attack(target: Entity) = harness.entities.attack(target)

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        val inv = harness.mcPlayer.inventory
        val a = inv.getItem(inventorySlot)
        val b = inv.getItem(hotbarSlot)
        inv.setItem(hotbarSlot, a)
        inv.setItem(inventorySlot, b)
    }

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        SimulatedPlayer.fromPlayer(harness.mcPlayer, input, false).also { it.yRot = yRot }

    override fun swing(hand: InteractionHand) = Unit
    override fun stab() = Unit

    override fun startUsingItem(hand: InteractionHand): Boolean {
        isUsingItem = true
        return true
    }

    override fun releaseUsingItem() {
        if (isUsingItem && harness.mcPlayer.mainHandItem.`is`(Items.BOW) && harness.drawTicks >= 18) {
            val inv = harness.mcPlayer.inventory
            val arrowSlot = (0 until 36).firstOrNull { inv.getItem(it).`is`(Items.ARROW) }
            if (arrowSlot != null) {
                harness.entities.launchProjectile(inv.getItem(arrowSlot), 3.0, 0.05, 9f)
            }
        }
        isUsingItem = false
    }

    override fun swapWithOffhand(inventorySlot: Int) = Unit

    override fun drop(inventorySlot: Int, wholeStack: Boolean) {
        val stack = harness.mcPlayer.inventory.getItem(inventorySlot)
        if (stack.isEmpty) return
        val count = if (wholeStack) stack.count else 1
        stack.shrink(count)
    }

    override fun takeFromContainer(containerSlot: Int) {
        val pos = harness.openChestPos ?: return
        val chest = harness.chests[pos] ?: return
        if (containerSlot !in chest.indices) return
        val stack = chest[containerSlot]
        if (stack.isEmpty) return
        harness.mcPlayer.inventory.add(stack.copy())
        chest[containerSlot] = ItemStack.EMPTY
    }

    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun closeContainer() {
        harness.openChestPos = null
    }
}

private class FakeChestMenu(private val items: MutableList<ItemStack>) : ContainerMenu {
    override val carried: AgentItemStack get() = AgentItemStack.EMPTY
    override val slots: List<Slot>
        get() = items.mapIndexed { idx, stack ->
            object : Slot {
                override val index: Int = idx
                override val item: AgentItemStack get() = stack.toAgent()
                override val isPlayerInventory: Boolean = false
                override val containerSlot: Int = idx
            }
        }
}
