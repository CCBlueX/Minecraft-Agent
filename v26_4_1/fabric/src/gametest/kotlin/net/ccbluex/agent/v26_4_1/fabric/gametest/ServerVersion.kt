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

package net.ccbluex.agent.v26_4_1.fabric.gametest

import com.viaversion.viafabricplus.ViaFabricPlus
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion
import net.ccbluex.gametest.harness.GameTestSetup
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.loader.api.FabricLoader

/**
 * Lets the client join the test server, which is on 26.3, through ViaFabricPlus.
 *
 * @agent claude-opus-5-6
 */
public object ServerVersion : GameTestSetup {

    override fun awaitClient(context: ClientGameTestContext) {
        if (FabricLoader.getInstance().isModLoaded("viafabricplus")) {
            context.runOnClient<RuntimeException> { ViaFabricPlus.api().setTargetVersion(ProtocolVersion.v26_3) }
        }
    }
}
