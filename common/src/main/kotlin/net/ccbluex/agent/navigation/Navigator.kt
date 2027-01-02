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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.run.RunSearch
import net.ccbluex.agent.navigation.run.Speedrun
import net.ccbluex.agent.navigation.walk.PlacedBlock
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.function.Consumer

/**
 * Walks the player of [body] to a goal given every tick: straight on where nothing is in the way, else along a
 * searched path, opening doors and, when allowed, breaking and placing blocks. A ridden vehicle is driven there
 * instead, and the player flies or glides where it can.
 *
 * With [Options.fastBridges], searches count level bridges as quick to cross, and while
 * [Options.placesBridgeFloors] another feature such as Scaffold places their floor and the walk only runs
 * across them; [bridgeAhead] tells when one comes up.
 *
 * The host calls [navigate], [tick], [press] or [halt] once every tick, before the keys of the tick are used, and
 * feeds world changes in through [blockChanged], [blockConfirmed] and [levelChanged]. [moveTo] and [follow] hand it a
 * walk to hold, which every [tick] goes on with until it ends; [walkTo] waits for one in suspend code. Every tick's
 * keys reach [Body.press] once, timed by [Options.minPressTicks] and [Options.minReleaseTicks] on a plain walk.
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L389-L443), [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L253-L328), [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L120-L166)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public class Navigator internal constructor(
    body: Body,
    options: Options,
    listener: Listener,
    executor: Executor,
) {

    @JvmOverloads
    public constructor(body: Body, options: Options = Options(), listener: Listener = Listener.NONE) :
        this(body, options, listener, ForkJoinPool.commonPool())

    /**
     * Read every tick; a new copy takes effect at once.
     */
    @Volatile
    public var options: Options = options

    private val engine = NavigatorEngine(body, { this.options }, listener, executor)
    private var walk: Walk? = null

    /**
     * Changes the keys of every tick last, as a rescue that keeps the player from walking off an edge does.
     */
    @InternalAgentApi
    public var guard: ((Input) -> Input)?
        get() = engine.context.guard
        set(value) {
            engine.context.guard = value
        }

    /**
     * Whether the walk places a floor only where a slip off it lands with more than half a full health bar left, as a
     * survival player bridges no ravine.
     */
    public var safeBridges: Boolean
        get() = engine.context.safeBridges
        set(value) {
            engine.context.safeBridges = value
        }

    /**
     * Whether a search for a way may start in this tick, asked only when one is due.
     *
     * @agent claude-opus-5-6
     */
    internal var canSearch: () -> Boolean
        get() = engine.context.canSearch
        set(value) {
            engine.context.canSearch = value
        }

    public val isActing: Boolean
        get() = engine.isActing

    /**
     * Whether the walk mines or places blocks in this step or the next, such as while bridging.
     */
    public val isBuilding: Boolean
        get() = engine.isBuilding

    /**
     * The level bridge steps in a row from this step of the path or the next, 0 without.
     */
    public val bridgeAhead: Int
        get() = engine.bridgeAhead

    /**
     * The blocks the path followed still places, empty without one.
     */
    public val placesAhead: List<BlockPos>
        get() = engine.placesAhead

    /**
     * The yaw a bridge is crossed along, null while not crossing one.
     */
    public val bridgeYRot: Float?
        get() = engine.bridgeYRot

    /**
     * Times following the path overshot it, so the aim lay behind the way the player moved.
     */
    public val overshoots: Int
        get() = engine.overshoots

    /**
     * Why to slow down: a sharp `turn` of the path just ahead, or the goal close (`approach`); null to go on.
     */
    public val slowdown: String?
        get() = engine.slowdown

    /**
     * The block the walk placed last, and whether the server kept it.
     */
    public val placement: PlacedBlock?
        get() = engine.placement

    /**
     * Whether the searches found no way closer to the goal, so the walk stays short of it.
     */
    public val isStranded: Boolean
        get() = engine.course.isStranded

    /**
     * Ticks in a row the walk has been [isStranded], 0 after a tick without a goal.
     */
    public val strandedTicks: Int
        get() = engine.strandedTicks

    /**
     * Whether the navigator holds a walk given by [moveTo] or [follow].
     */
    public val isInProgress: Boolean
        get() = walk != null

    /**
     * The search of the run the player stands for, null while it does not; cancelled, the player starts with the best
     * run so far.
     *
     * @agent claude-opus-5-6
     */
    public val runSearch: RunSearch?
        get() = engine.course.travel.run.search

    /**
     * Whether the player stands still enough for a click in its inventory: no movement key held the tick before and
     * no sprint, as a player stops to open it.
     */
    internal val canClickInventory: Boolean
        get() = engine.context.canClickInventory

    /**
     * Where the walk heads: the aim of a block action, else the way to the next point, else the movement keys.
     */
    public fun movementRotation(): ViewRotation = engine.movementRotation()

    /**
     * Moves one tick towards [goal], within [radius]; true if the movement is a plain walk other features may add
     * to, such as an extra jump.
     *
     * @agent claude-sonnet-5-5
     */
    public fun navigate(goal: Vec3, radius: Double): Boolean = navigate(NearDestination(goal, radius))

    /**
     * Moves one tick towards [destination], see [navigate].
     *
     * @agent claude-opus-5-6
     */
    public fun navigate(destination: Destination): Boolean = engine.navigate(destination)

    /**
     * Walks to [goal] on every [tick] until within [radius]; [ended] hears how it ended. Ends the walk held before
     * with [Ending.STOPPED].
     */
    @JvmOverloads
    public fun moveTo(goal: Vec3, radius: Double = DestinationSource.DEFAULT_RADIUS, ended: Consumer<Ending>? = null) {
        moveTo(NearDestination(goal, radius), ended)
    }

    /**
     * Walks to [destination] as [moveTo] does, such as until the player touches a
     * [net.ccbluex.agent.pathfinder.route.BoxDestination].
     *
     * @agent claude-opus-5-6
     */
    @JvmOverloads
    public fun moveTo(destination: Destination, ended: Consumer<Ending>? = null) {
        hold(Walk(Walk.Fixed(destination), endsOnArrival = true, ended))
    }

    /**
     * Works out a run from where the player stands to within [radius] of [goal] without playing it, see [RunSearch].
     *
     * @agent claude-opus-5-6
     */
    @JvmOverloads
    public fun searchRun(
        goal: Vec3,
        radius: Double = DestinationSource.DEFAULT_RADIUS,
        speedrun: Speedrun = options.speedrun ?: Speedrun(),
    ): RunSearch = searchRun(NearDestination(goal, radius), speedrun)

    /**
     * @agent claude-opus-5-6
     */
    @JvmOverloads
    public fun searchRun(destination: Destination, speedrun: Speedrun = options.speedrun ?: Speedrun()): RunSearch =
        engine.course.travel.run.search(destination, speedrun)

    /**
     * Walks to the goal [source] gives every [tick], standing still while it gives none; ends only halted.
     */
    @JvmOverloads
    public fun follow(source: DestinationSource, ended: Consumer<Ending>? = null) {
        hold(Walk(source, endsOnArrival = false, ended))
    }

    /**
     * Goes on with the held walk for one tick, or halts without one; true for a plain walk, as [navigate]. A tick
     * something else moves the player ([navigate] to another goal, [press], [halt]) pauses the walk.
     */
    public fun tick(): Boolean {
        val walk = walk ?: return false.also { engine.rest() }
        val destination = walk.source.destination()
        if (this.walk !== walk) {
            return false
        }
        if (destination == null) {
            engine.rest()
            return false
        }
        val plainWalk = navigate(destination)
        walk.tick(engine.course.arrived, isStranded)?.let { ending ->
            this.walk = null
            walk.end(ending)
        }
        return plainWalk
    }

    /**
     * Presses [keys] something else picked this tick, such as an ability; the held walk pauses meanwhile.
     */
    public fun press(keys: Input, exact: Boolean) {
        engine.idleForPress(keys, exact)
    }

    internal fun startWalk(destination: Destination, ended: Consumer<Ending>): Walk =
        Walk(Walk.Fixed(destination), endsOnArrival = true, ended).also(::hold)

    internal fun drop(walk: Walk) {
        if (this.walk === walk) this.walk = null
    }

    private fun hold(walk: Walk?) {
        val old = this.walk
        this.walk = walk
        old?.end(Ending.STOPPED)
    }

    /**
     * The keys the last tick pressed, none after [halt].
     */
    public val input: Input
        get() = engine.lastInput

    /**
     * For ticks without a goal; presses nothing, the keys are the host's or the user's again.
     */
    public fun halt() {
        engine.halt()
    }

    /**
     * [Body.useItemOn], sent only when the rotation the server has hits that face of that block first, as the game's
     * pick does, unless [Options.canClickThroughBlocks]; false when refused, so the caller moves or turns first.
     *
     * @agent claude-opus-5-5
     */
    public fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = engine.useItemOn(hand, hit)

    /**
     * [Body.startDestroy], refused as [useItemOn] is.
     *
     * @agent claude-opus-5-5
     */
    public fun startDestroy(pos: BlockPos, face: Direction): Boolean = engine.startDestroy(pos, face)

    /**
     * [Body.continueDestroy], checked every tick as [useItemOn] is; once refused, as when a block comes between
     * mid-dig, the dig is let go of ([Body.stopDestroy]) and has to start again.
     *
     * @agent claude-opus-5-5
     */
    public fun continueDestroy(pos: BlockPos, face: Direction): Boolean = engine.continueDestroy(pos, face)

    /**
     * Whether a click on [face] of [pos] would go out now, as [useItemOn] checks it; callers that turned to the face
     * wait for it, since the server gets the new rotation a tick or more later.
     *
     * @agent claude-opus-5-5
     */
    public fun canClick(pos: BlockPos, face: Direction): Boolean = engine.canClick(pos, face)

    /**
     * Whether a hit on [entity] may go out: no solid block stands between the eyes and it where the rotation the
     * server has meets it, unless [Options.canClickThroughBlocks].
     *
     * @agent claude-opus-5-5
     */
    public fun canHit(entity: Entity): Boolean = engine.canHit(entity)

    /**
     * Turns the camera towards [point] after this tick, for ticks something else moves the player.
     */
    public fun lookAt(point: Vec3) {
        engine.lookAt(point)
    }

    /**
     * Turns the camera the way navigation goes, once the player moved this tick and the server got its rotation. A
     * host that does not call it gets the turn at the start of the next [navigate] or [halt].
     */
    public fun turnView() {
        engine.turnView()
    }

    /**
     * For when the owner stops; ends the held walk with [Ending.STOPPED].
     *
     * @agent gemini-4-neon
     */
    public fun stop() {
        hold(null)
        engine.stop()
    }

    /**
     * A block changed, so routes through it are searched again.
     */
    public fun blockChanged(pos: BlockPos) {
        engine.blockChanged(pos)
    }

    /**
     * The server sent the block at [pos], which judges a block placed there. A block it put back after a break is
     * never broken again, and the walk is searched again at once.
     */
    public fun blockConfirmed(pos: BlockPos, state: BlockState) {
        engine.blockConfirmed(pos, state)
    }

    /**
     * The server said it will not let the block being broken go, as games do where only blocks players placed break:
     * the block the walk last dug is never broken again, and the walk is searched again around it.
     */
    public fun breakRefused() {
        engine.breakRefused()
    }

    /**
     * The player went to another level or reconnected.
     *
     * @agent gemini-4-neon
     */
    public fun levelChanged() {
        hold(null)
        engine.levelChanged()
    }

    /**
     * The server set the player back to another position. Setbacks repeated close together mark every feet block
     * the player was refused at there as stuck spots, so the walk is searched again around them.
     */
    public fun positionCorrected() {
        engine.positionCorrected()
    }

    public companion object {
        /**
         * Stranded ticks in a row that end a walk to a fixed goal as [Ending.UNREACHABLE].
         */
        public const val UNREACHABLE_TICKS: Int = 40
    }

}

/**
 * Walks to [goal] and returns how it ended, waiting on the coroutine's [net.ccbluex.agent.tick.Ticker]; the host
 * goes on calling [Navigator.tick]. Cancelling the caller or a failing requirement drops the walk without a report.
 *
 * @agent claude-opus-5-5
 */
public suspend fun Navigator.walkTo(goal: Vec3, radius: Double = DestinationSource.DEFAULT_RADIUS): Ending =
    walkTo(NearDestination(goal, radius))

/**
 * Walks to [destination], see [walkTo].
 *
 * @agent claude-opus-5-5
 */
public suspend fun Navigator.walkTo(destination: Destination): Ending {
    var ending: Ending? = null
    val walk = startWalk(destination) { ending = it }
    try {
        tickUntil { ending != null }
        return checkNotNull(ending)
    } finally {
        if (ending == null) drop(walk)
    }
}
