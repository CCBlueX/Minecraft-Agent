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

package net.ccbluex.agent.skills.farm

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.item.Item

/**
 * One thing to do on a farm.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal sealed interface Work {

    /**
     * What a failed try is remembered by, so it is not tried again this time round.
     */
    val key: Any

    data class Harvest(val pos: BlockPos) : Work {
        override val key: Any get() = this
    }

    data class Sow(val soil: BlockPos, val seed: Item) : Work {
        override val key: Any get() = soil to Sow::class
    }

    data class Fertilize(val pos: BlockPos) : Work {
        override val key: Any get() = this
    }

    data class Till(val pos: BlockPos) : Work {
        override val key: Any get() = this
    }

    data class Water(val pos: BlockPos) : Work {
        override val key: Any get() = this
    }

    data class PickUp(val item: ItemEntity) : Work {
        override val key: Any get() = item.id to PickUp::class
    }
}
