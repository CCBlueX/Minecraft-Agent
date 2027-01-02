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

package net.ccbluex.agent.v26_4_1.fabric.gametest.singleplayer

import net.ccbluex.agent.v26_4_1.fabric.gametest.autoWalk
import net.ccbluex.agent.v26_4_1.fabric.gametest.autoWalkStages
import net.ccbluex.agent.v26_4_1.fabric.gametest.blockSight
import net.ccbluex.agent.v26_4_1.fabric.gametest.boatCrossing
import net.ccbluex.agent.v26_4_1.fabric.gametest.building
import net.ccbluex.agent.v26_4_1.fabric.gametest.climbingOut
import net.ccbluex.agent.v26_4_1.fabric.gametest.dangers
import net.ccbluex.agent.v26_4_1.fabric.gametest.depositing
import net.ccbluex.agent.v26_4_1.fabric.gametest.eating
import net.ccbluex.agent.v26_4_1.fabric.gametest.eatingOnTheWay
import net.ccbluex.agent.v26_4_1.fabric.gametest.elytraTravel
import net.ccbluex.agent.v26_4_1.fabric.gametest.exploring
import net.ccbluex.agent.v26_4_1.fabric.gametest.farming
import net.ccbluex.agent.v26_4_1.fabric.gametest.fillingLava
import net.ccbluex.agent.v26_4_1.fabric.gametest.flightNavigation
import net.ccbluex.agent.v26_4_1.fabric.gametest.gatherLogs
import net.ccbluex.agent.v26_4_1.fabric.gametest.gatherStone
import net.ccbluex.agent.v26_4_1.fabric.gametest.hunting
import net.ccbluex.agent.v26_4_1.fabric.gametest.keyTiming
import net.ccbluex.agent.v26_4_1.fabric.gametest.litematicaBuilding
import net.ccbluex.agent.v26_4_1.fabric.gametest.parkourAssist
import net.ccbluex.agent.v26_4_1.fabric.gametest.parkourEdge
import net.ccbluex.agent.v26_4_1.fabric.gametest.playerMotion
import net.ccbluex.agent.v26_4_1.fabric.gametest.playerSimulation
import net.ccbluex.agent.v26_4_1.fabric.gametest.rideNavigation
import net.ccbluex.agent.v26_4_1.fabric.gametest.sheltering
import net.ccbluex.agent.v26_4_1.fabric.gametest.sleeping
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpBase
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpCombat
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpFarm
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpGear
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpKit
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpMarket
import net.ccbluex.agent.v26_4_1.fabric.gametest.smpStations
import net.ccbluex.agent.v26_4_1.fabric.gametest.tilling
import net.ccbluex.agent.v26_4_1.fabric.gametest.tunnelGlide
import net.ccbluex.agent.v26_4_1.fabric.gametest.turning
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkBlocked
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkBridge
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkClimb
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkEnding
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkNavigation
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkParkour
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkParkourSpeed
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkSneak
import net.ccbluex.agent.v26_4_1.fabric.gametest.walkSwim
import net.ccbluex.gametest.harness.SingleplayerGameTest
import net.ccbluex.gametest.harness.TestWorld

/**
 * @agent claude-opus-5-5
 */
public class WalkNavigationGameTest : SingleplayerGameTest(walkNavigation)

/**
 * @agent claude-opus-5-5
 */
public class WalkBlockedGameTest : SingleplayerGameTest(walkBlocked)

/**
 * @agent claude-opus-5-5
 */
public class WalkClimbGameTest : SingleplayerGameTest(walkClimb)

/**
 * @agent claude-opus-5-5
 */
public class WalkSneakGameTest : SingleplayerGameTest(walkSneak)

/**
 * @agent claude-opus-5-5
 */
public class WalkBridgeGameTest : SingleplayerGameTest(walkBridge)

/**
 * @agent claude-opus-5-5
 */
public class WalkSwimGameTest : SingleplayerGameTest(walkSwim)

/**
 * @agent claude-opus-5-5
 */
public class WalkParkourGameTest : SingleplayerGameTest(walkParkour)

/**
 * @agent claude-opus-5-5
 */
public class WalkParkourSpeedGameTest : SingleplayerGameTest(walkParkourSpeed)

/**
 * @agent claude-opus-5-5
 */
public class AutoWalkGameTest : SingleplayerGameTest(autoWalk)

/**
 * @agent claude-opus-5-5
 */
public class AutoWalkStagesGameTest : SingleplayerGameTest(autoWalkStages)

/**
 * @agent claude-opus-5-5
 */
public class ParkourAssistGameTest : SingleplayerGameTest(parkourAssist)

/**
 * @agent claude-opus-5-5
 */
public class ParkourEdgeGameTest : SingleplayerGameTest(parkourEdge)

/**
 * @agent claude-opus-5-5
 */
public class FlightNavigationGameTest : SingleplayerGameTest(flightNavigation)

/**
 * @agent claude-opus-5-5
 */
public class ElytraTravelGameTest : SingleplayerGameTest(elytraTravel)

/**
 * @agent claude-opus-5-5
 */
public class TunnelGlideGameTest : SingleplayerGameTest(TestWorld.VOID, tunnelGlide)

/**
 * @agent claude-opus-5-5
 */
public class RideNavigationGameTest : SingleplayerGameTest(rideNavigation)

/**
 * @agent claude-opus-5-5
 */
public class PlayerMotionGameTest : SingleplayerGameTest(playerMotion)

/**
 * @agent claude-opus-5-5
 */
public class PlayerSimulationGameTest : SingleplayerGameTest(playerSimulation)

/**
 * @agent claude-opus-5-5
 */
public class BlockSightGameTest : SingleplayerGameTest(blockSight)

/**
 * @agent claude-opus-5-5
 */
public class WalkEndingGameTest : SingleplayerGameTest(walkEnding)

/**
 * @agent claude-opus-5-5
 */
public class TurningGameTest : SingleplayerGameTest(turning)

/**
 * @agent claude-opus-5-5
 */
public class KeyTimingGameTest : SingleplayerGameTest(keyTiming)

/**
 * @agent claude-opus-5-5
 */
public class EatingGameTest : SingleplayerGameTest(eating)

/**
 * @agent claude-opus-5-5
 */
public class BuildGameTest : SingleplayerGameTest(building)

/**
 * @agent claude-opus-5-5
 */
public class LitematicaBuildGameTest : SingleplayerGameTest(litematicaBuilding)

/**
 * @agent claude-opus-5-5
 */
public class GatherLogsGameTest : SingleplayerGameTest(gatherLogs)

/**
 * @agent claude-opus-5-5
 */
public class GatherStoneGameTest : SingleplayerGameTest(gatherStone)

/**
 * @agent claude-opus-5-5
 */
public class ExploreGameTest : SingleplayerGameTest(exploring)

/**
 * @agent claude-opus-5-5
 */
public class HuntGameTest : SingleplayerGameTest(hunting)

/**
 * @agent claude-opus-5-5
 */
public class SleepGameTest : SingleplayerGameTest(sleeping)

/**
 * @agent claude-opus-5-5
 */
public class ShelterGameTest : SingleplayerGameTest(sheltering)

/**
 * @agent claude-opus-5-5
 */
public class ClimbOutGameTest : SingleplayerGameTest(climbingOut)

/**
 * @agent claude-opus-5-5
 */
public class LavaGameTest : SingleplayerGameTest(fillingLava)

/**
 * @agent claude-opus-5-5
 */
public class DangersGameTest : SingleplayerGameTest(dangers)

/**
 * @agent claude-opus-5-5
 */
public class FarmGameTest : SingleplayerGameTest(farming)

/**
 * @agent claude-opus-5-5
 */
public class TillGameTest : SingleplayerGameTest(tilling)

/**
 * @agent claude-opus-5-5
 */
public class DepositGameTest : SingleplayerGameTest(depositing)

/**
 * @agent gemini-4-neon
 */
public class BoatCrossingGameTest : SingleplayerGameTest(boatCrossing)

/**
 * @agent gemini-4-neon
 */
public class EatingOnTheWayGameTest : SingleplayerGameTest(eatingOnTheWay)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpBaseGameTest : SingleplayerGameTest(smpBase)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpCombatGameTest : SingleplayerGameTest(smpCombat)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpFarmGameTest : SingleplayerGameTest(smpFarm)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpGearGameTest : SingleplayerGameTest(smpGear)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpKitGameTest : SingleplayerGameTest(smpKit)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpMarketGameTest : SingleplayerGameTest(smpMarket)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public class SmpStationsGameTest : SingleplayerGameTest(smpStations)
