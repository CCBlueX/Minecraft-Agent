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

package net.ccbluex.agent.v26_4_1.paper.body

import net.ccbluex.agent.bukkit.body.Reflect
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.server.level.ChunkMap
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.component.UseEffects
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import org.bukkit.Bukkit
import org.bukkit.craftbukkit.CraftServer
import org.bukkit.craftbukkit.entity.CraftPlayer
import org.bukkit.metadata.MetadataStoreBase
import java.lang.Boolean as JavaBoolean
import java.util.EnumSet
import java.util.UUID
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

@Suppress("DEPRECATION")
private val METADATA = Reflect.field(MetadataStoreBase::class.java, "metadataMap")
private val HIDDEN = Reflect.field(CraftPlayer::class.java, "invertedVisibilityEntities")
private val UPDATE_PLAYER_STATUS = Reflect.method(
    ChunkMap::class.java,
    "updatePlayerStatus",
    ServerPlayer::class.java,
    JavaBoolean.TYPE,
)
private const val MINOR_COLLISION_MIN_LENGTH_SQR = 1.0E-5f
private const val MINOR_COLLISION_ANGLE = 0.13962634f

/**
 * Builds the player info packet clients require before spawning a bot entity.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BotPlayer.infoPacket(): ClientboundPlayerInfoUpdatePacket {
    val profile = gameProfile
    val entry = ClientboundPlayerInfoUpdatePacket.Entry(
        profile.id(), profile, false, 0, GameType.SURVIVAL, null, true, 0, null,
    )
    return ClientboundPlayerInfoUpdatePacket(
        EnumSet.of(
            ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
        ),
        entry,
    )
}

/**
 * Strips player info entries and server metadata left behind when a bot player is removed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@Suppress("UNCHECKED_CAST")
internal fun BotPlayer.cleanupOnRemoval() {
    val id = getUUID()
    val server = level().server
    val packet = ClientboundPlayerInfoRemovePacket(listOf(id))
    for (viewer in server.playerList.players) {
        (HIDDEN.get(viewer.bukkitEntity) as MutableMap<UUID, *>).remove(id)
        viewer.connection.send(packet)
    }
    val store = (Bukkit.getServer() as CraftServer).playerMetadata
    val prefix = "$id:"
    synchronized(store) {
        (METADATA.get(store) as MutableMap<String, *>).keys.removeIf { it.startsWith(prefix) }
    }
    setServerLevel(server.overworld())
}

/**
 * Sends tab-list removal packets for viewers whose grace period has elapsed.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BotPlayer.flushDueTabRemovals(tabRemovals: MutableMap<ServerPlayer, Int>) {
    val packet = ClientboundPlayerInfoRemovePacket(listOf(getUUID()))
    val due = tabRemovals.entries.iterator()
    while (due.hasNext()) {
        val (viewer, at) = due.next()
        if (at > tickCount) continue
        if (!viewer.hasDisconnected()) viewer.connection.send(packet)
        due.remove()
    }
}

/**
 * Scales movement axes to reach unit-square diagonal corners, matching client input modification.
 *
 * @agent gemini-4-neon
 */
internal fun stretchInputScale(strafe: Float, forward: Float): Float {
    val length = Mth.sqrt(strafe * strafe + forward * forward)
    if (length <= 0f) return 1f
    val absX = abs(strafe / length)
    val absZ = abs(forward / length)
    val tan = if (absZ > absX) absX / absZ else absZ / absX
    return minOf(length * Mth.sqrt(1f + tan * tan), 1f) / length
}

/**
 * Adds a bot to [level] as Citizens adds its NPCs: no view distance while the chunk map takes the player in.
 *
 * @agent claude-opus-5-5
 */
internal inline fun <T> withoutViewDistance(level: ServerLevel, add: () -> T): T {
    val chunkMap = level.chunkSource.chunkMap
    val viewDistance = chunkMap.serverViewDistance
    chunkMap.serverViewDistance = -1
    try {
        return add()
    } finally {
        chunkMap.serverViewDistance = viewDistance
    }
}

/**
 * Whether a shield took the whole hit: some damage went to [blocking] (negative, as the damage modifier counts it)
 * and none of [damage] is left. Such a hit makes no hurt sound.
 *
 * @agent claude-opus-5-5
 */
internal fun isFullyBlocked(damage: Float, blocking: Double): Boolean = damage <= 0f && blocking < 0.0

/**
 * Removes [BotPlayer] from its level player list and updates its chunk map tracking status.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.leaveBotPlayerList() {
    val level = level()
    level.players().remove(this)
    Reflect.invoke(UPDATE_PLAYER_STATUS, level.chunkSource.chunkMap, this, false)
}

/**
 * Puts [BotPlayer] into its level's player list as a joined player is, so mobs, spawners and chunks count it.
 *
 * @agent claude-opus-5-6
 */
internal fun BotPlayer.joinBotPlayerList() {
    val level = level()
    level.players().add(this)
    Reflect.invoke(UPDATE_PLAYER_STATUS, level.chunkSource.chunkMap, this, true)
}

/**
 * Computes scaled strafe and forward impulses for [BotPlayer] with item-use, crouch, and diagonal stretching.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.computeScaledInputs(rawStrafe: Float, rawForward: Float): Pair<Float, Float> {
    var strafe = rawStrafe
    var forward = rawForward
    val length = Mth.sqrt(strafe * strafe + forward * forward)
    if (length > 1f) {
        strafe /= length
        forward /= length
    }
    if (length <= 0f) return strafe to forward
    strafe *= INPUT_FRICTION
    forward *= INPUT_FRICTION
    if (isUsingItem && !isPassenger) {
        val effects = getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT)
        strafe *= effects.speedMultiplier()
        forward *= effects.speedMultiplier()
    }
    if (isCrouching || isVisuallyCrawling) {
        val sneaking = getAttributeValue(Attributes.SNEAKING_SPEED).toFloat()
        strafe *= sneaking
        forward *= sneaking
    }
    val scale = stretchInputScale(strafe, forward)
    return (strafe * scale) to (forward * scale)
}

/**
 * Returns whether [movement] aligns closely enough with input impulses at [yRot] to count as a minor collision.
 *
 * @agent gemini-4-neon
 */
internal fun isMinorCollision(xxa: Float, zza: Float, yRot: Float, movement: Vec3): Boolean {
    val rad = (yRot * Mth.DEG_TO_RAD).toDouble()
    val sin = Mth.sin(rad).toDouble()
    val cos = Mth.cos(rad).toDouble()
    val wantedX = xxa * cos - zza * sin
    val wantedZ = zza * cos + xxa * sin
    val wantedLengthSqr = wantedX * wantedX + wantedZ * wantedZ
    val movedLengthSqr = movement.x * movement.x + movement.z * movement.z
    if (wantedLengthSqr < MINOR_COLLISION_MIN_LENGTH_SQR || movedLengthSqr < MINOR_COLLISION_MIN_LENGTH_SQR) {
        return false
    }
    val dot = wantedX * movement.x + wantedZ * movement.z
    val cosine = (dot / sqrt(wantedLengthSqr * movedLengthSqr)).coerceIn(-1.0, 1.0)
    return acos(cosine) < MINOR_COLLISION_ANGLE
}
