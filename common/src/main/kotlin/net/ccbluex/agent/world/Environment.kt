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
package net.ccbluex.agent.world

/**
 * What the game does to beds, respawn anchors and water at a place.
 *
 * @property canSleep whether a bed lets anyone sleep, or explodes
 * @property respawnAnchorWorks whether a charged respawn anchor is a place to spawn at, or explodes
 * @property waterEvaporates whether water from a bucket is gone at once
 * @agent claude-opus-5-6
 */
public data class Environment(
    public val canSleep: Boolean,
    public val respawnAnchorWorks: Boolean,
    public val waterEvaporates: Boolean,
)
