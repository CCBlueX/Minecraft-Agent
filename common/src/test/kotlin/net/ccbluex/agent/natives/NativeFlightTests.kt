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

package net.ccbluex.agent.natives

import net.ccbluex.agent.pathfinder.Flyer
import net.ccbluex.agent.pathfinder.flight.FlightRoutingTest
import net.ccbluex.agent.pathfinder.glide.GlideRoutingTest
import net.ccbluex.agent.pathfinder.glide.PassageTest
import net.ccbluex.agent.navigation.flight.FollowerTest as FlightFollowerTest

/**
 * @agent claude-opus-5-6
 */
class NativeFlightRoutingTest : FlightRoutingTest() {
    override val flyer get() = Flyer.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
class NativeGlideRoutingTest : GlideRoutingTest() {
    override val flyer get() = Flyer.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
class NativePassageTest : PassageTest() {
    override val flyer get() = Flyer.NATIVE
}

/**
 * @agent claude-opus-5-6
 */
internal class NativeFlightFollowerTest : FlightFollowerTest() {
    override val flyer get() = Flyer.NATIVE
}
