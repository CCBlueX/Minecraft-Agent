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

package net.ccbluex.agent.v26_4_1.fabric.mixin;

import net.ccbluex.agent.v26_4_1.fabric.ClientHooks;
import net.minecraft.client.MouseHandler;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A turn of the mouse hands the view back to the user for a while.
 *
 * @agent gemini-4-neon
 */
@NullMarked
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    /**
     * @agent gemini-4-neon
     */
    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void agent$mouseTurned(double timeDelta, CallbackInfo info) {
        if (accumulatedDX != 0.0 || accumulatedDY != 0.0) {
            ClientHooks.mouseTurned();
        }
    }

}
