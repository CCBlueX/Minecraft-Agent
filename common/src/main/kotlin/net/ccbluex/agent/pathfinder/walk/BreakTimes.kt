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

package net.ccbluex.agent.pathfinder.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.ToDoubleFunction
import kotlin.math.ceil

/**
 * Ticks to mine a block with the best of the copied hotbar tools, for a player with the attributes and effects of when
 * they were copied. Safe to read from any thread.
 *
 * From LiquidBounce: [Settings.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Settings.kt#L108-L148)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-6
 */
public class BreakTimes private constructor(
    private val tools: List<Tool>,
    private val share: Float,
) : ToDoubleFunction<BlockState> {

    private class Tool(val stack: ItemStack, val efficiency: Float)

    /**
     * @agent claude-fable-5-2
     * @agent claude-opus-5-6
     */
    override fun applyAsDouble(state: BlockState): Double {
        val hardness = state.getDestroySpeed(EmptyBlockGetter, BlockPos.ZERO)
        return when {
            hardness < 0f || share <= 0f -> Double.POSITIVE_INFINITY
            hardness == 0f -> 1.0
            else -> tools.minOf { ticks(it, state, hardness) }
        }
    }

    /**
     * @agent claude-fable-5-2
     * @agent claude-opus-5-6
     */
    private fun ticks(tool: Tool, state: BlockState, hardness: Float): Double {
        val harvests = !state.requiresCorrectToolForDrops() || tool.stack.isCorrectToolForDrops(state)
        val progress = tool.stack.miningSpeed(state, tool.efficiency) * share / hardness / if (harvests) 30f else 100f
        return if (progress > 0f) ceil(1.0 / progress) else Double.POSITIVE_INFINITY
    }

    public companion object {

        /**
         * Copies the tools in [hotbar] and what makes [player] mine faster or slower. Call on the game thread.
         *
         * @agent claude-fable-5-2
         * @agent claude-opus-5-5
         * @agent claude-opus-5-6
         */
        public fun capture(player: Player, hotbar: List<ItemStack>): BreakTimes {
            val own = player.miningEfficiency.toFloat()
            val tools = hotbar.filterNot { it.isEmpty }.map { Tool(it.copy(), own + it.miningEfficiency) }
            return BreakTimes(tools + Tool(ItemStack.EMPTY, own), player.miningShare())
        }

        /**
         * What the effects, attributes and water around the eyes leave of a tool's speed.
         *
         * @agent claude-opus-5-6
         */
        private fun Player.miningShare(): Float {
            val hastes = listOfNotNull(getEffect(MobEffects.HASTE), getEffect(MobEffects.CONDUIT_POWER))
            val haste = 1f + (hastes.maxOfOrNull { it.amplifier + 1 } ?: 0) * 0.2f
            val fatigue = getEffect(MobEffects.MINING_FATIGUE)?.let { level().mechanics.fatigue(it.amplifier) } ?: 1f
            val submerged = if (isEyeInWater()) getAttributeValue(Attributes.SUBMERGED_MINING_SPEED).toFloat() else 1f
            return haste * fatigue * getAttributeValue(Attributes.BLOCK_BREAK_SPEED).toFloat() * submerged
        }
    }

}
