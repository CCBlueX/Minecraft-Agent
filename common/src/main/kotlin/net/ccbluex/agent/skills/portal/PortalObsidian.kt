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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items

/**
 * Places any carried obsidian into missing frame cells of [site], using a compact 2-block step and top corner anchor
 * when carrying enough obsidian to finish the frame without lava casting.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placeCarriedObsidian(site: PortalSite) {
    val missing = site.missingFrame(body.level)
    if (missing.isEmpty() || slotOfItem(Items.OBSIDIAN) == null) return
    val fullObsidian = body.player.inventory.countItem(Items.OBSIDIAN) >= missing.size
    val surface = body.level.getBlockState(site.at(0, 0, 1)).canBeReplaced()
    val groundMaxY = site.origin.y + if (surface) 1 else 2
    for (corner in listOf(site.at(0, 0, 0), site.at(3, 0, 0))) {
        if (body.level.getBlockState(corner).canBeReplaced()) buildingSlot()?.let { placePortalBlock(it, corner) }
    }
    for (cell in missing.filter { it.y <= groundMaxY }) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        val state = body.level.getBlockState(cell)
        if (!state.canBeReplaced() && !dig(cell, forDrops = false)) continue
        placePortalBlock(slot, cell)
    }
    val upper = site.missingFrame(body.level).filter { it.y > groundMaxY }
    if (upper.isEmpty() || slotOfItem(Items.OBSIDIAN) == null) return
    if (!fullObsidian) {
        placeObsidianCells(upper)
        return
    }
    placeUpperObsidianWithStep(site, surface)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeUpperObsidianWithStep(site: PortalSite, surface: Boolean) {
    val stepStand = site.at(0, if (surface) 0 else 1, 1)
    goTo(Vec3.atBottomCenterOf(stepStand), 0.55)
    val steps = if (surface) {
        listOf(site.at(3, 0, 1), site.at(3, 1, 1), site.at(2, 0, 1), site.at(2, 1, 1), site.at(1, 0, 1))
    } else {
        listOf(site.at(3, 1, 1), site.at(3, 2, 1), site.at(2, 1, 1))
    }
    for (pos in steps) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (body.player.boundingBox.intersects(AABB(pos))) goTo(Vec3.atBottomCenterOf(stepStand), 0.45)
        placePortalBlock(buildingSlot() ?: break, pos)
    }
    if (surface) {
        goTo(Vec3.atBottomCenterOf(site.at(1, 1, 1)), 0.55)
        placeObsidianCells(listOf(site.at(0, 2, 0), site.at(3, 2, 0)))
        if (body.level.getBlockState(site.at(3, 2, 1)).canBeReplaced()) {
            buildingSlot()?.let { placePortalBlock(it, site.at(3, 2, 1)) }
        }
    }
    goTo(Vec3.atBottomCenterOf(site.at(2, 2, 1)), 0.55)
    goTo(Vec3.atBottomCenterOf(site.at(3, 3, 1)), 0.55)
    placeObsidianCells(listOf(site.at(0, 3, 0), site.at(3, 3, 0)))
    if (site.topBar.any { !body.level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) placeTopBarObsidian(site)
    placeObsidianCells(site.missingFrame(body.level))
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeTopBarObsidian(site: PortalSite) {
    val leftCorner = site.at(0, 4, 0)
    val hasLeft = !body.level.getBlockState(leftCorner).canBeReplaced() ||
        buildingSlot()?.let { placePortalBlock(it, leftCorner) } == true
    val orderedTop = if (hasLeft) {
        listOf(site.at(1, 4, 0), site.at(2, 4, 0))
    } else {
        val right = site.at(3, 4, 0)
        if (body.level.getBlockState(right).canBeReplaced()) buildingSlot()?.let { placePortalBlock(it, right) }
        listOf(site.at(2, 4, 0), site.at(1, 4, 0))
    }
    placeObsidianCells(orderedTop)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeObsidianCells(cells: List<BlockPos>) {
    for (cell in cells) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        if (body.level.getBlockState(cell).canBeReplaced()) placePortalBlock(slot, cell)
    }
}
