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

use super::SharedWorld;
use crate::timer::Timer;
use azalea::ecs::prelude::*;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use minecraft_agent::world::WorldBorder;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Copy, Debug)]
pub(crate) struct Border {
    center: [f64; 2],
    from: f64,
    to: f64,
    left: u64,
    lasts: u64,
    max: f64,
}

impl Border {
    fn resize(&mut self, from: f64, to: f64, ticks: u64) {
        self.from = from;
        self.to = to;
        (self.left, self.lasts) = (ticks, ticks);
    }

    fn follow(&mut self, packet: &ClientboundGamePacket) {
        match packet {
            ClientboundGamePacket::InitializeBorder(packet) => {
                self.center = [packet.new_center_x, packet.new_center_z];
                self.resize(packet.old_size, packet.new_size, packet.lerp_time);
                self.max = f64::from(packet.new_absolute_max_size);
            }
            ClientboundGamePacket::SetBorderCenter(packet) => {
                self.center = [packet.new_center_x, packet.new_center_z];
            }
            ClientboundGamePacket::SetBorderSize(packet) => {
                self.resize(packet.size, packet.size, 0);
            }
            ClientboundGamePacket::SetBorderLerpSize(packet) => {
                self.resize(packet.old_size, packet.new_size, packet.lerp_time);
            }
            _ => {}
        }
    }

    fn bounds(&self) -> WorldBorder {
        let part = match self.left {
            0 => 1.0,
            left => (self.lasts - left) as f64 / self.lasts as f64,
        };
        let half = (self.from + (self.to - self.from) * part) / 2.0;
        let limit = |at: f64| at.clamp(-self.max, self.max);
        WorldBorder {
            min_x: limit(self.center[0] - half),
            min_z: limit(self.center[1] - half),
            max_x: limit(self.center[0] + half),
            max_z: limit(self.center[1] + half),
        }
    }
}

impl Default for Border {
    fn default() -> Self {
        Self {
            center: [0.0; 2],
            from: 59_999_968.0,
            to: 59_999_968.0,
            left: 0,
            lasts: 0,
            max: 29_999_984.0,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn update_border(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut borders: Query<&mut Border>,
    mut commands: Commands,
) {
    for event in packets.read() {
        if !matches!(
            &*event.packet,
            ClientboundGamePacket::InitializeBorder(_)
                | ClientboundGamePacket::SetBorderCenter(_)
                | ClientboundGamePacket::SetBorderSize(_)
                | ClientboundGamePacket::SetBorderLerpSize(_)
        ) {
            continue;
        }
        if let Ok(mut border) = borders.get_mut(event.entity) {
            border.follow(&event.packet);
        } else if let Ok(mut bot) = commands.get_entity(event.entity) {
            let packet = Arc::clone(&event.packet);
            let follow = move |mut border: Mut<Border>| border.follow(&packet);
            bot.entry::<Border>().or_default().and_modify(follow);
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn share_border(bots: Query<(&SharedWorld, &Border), Changed<Border>>) {
    for (world, border) in &bots {
        world.0.write().border = border.bounds();
    }
}

/// @agent claude-opus-5-6
pub(super) fn tick_border(timer: Option<Res<Timer>>, mut borders: Query<&mut Border>) {
    if timer.is_some_and(|timer| !timer.runs_normally()) {
        return;
    }
    for mut border in &mut borders {
        if border.left > 0 {
            border.left -= 1;
        }
    }
}
