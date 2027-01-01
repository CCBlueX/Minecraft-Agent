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
use azalea::ecs::prelude::*;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use minecraft_agent::world::WorldBorder;
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
#[derive(Clone, Component, Copy, Debug)]
pub(crate) struct Border {
    center: [f64; 2],
    from: f64,
    to: f64,
    since: Instant,
    lasts: Duration,
}

impl Border {
    fn resize(&mut self, from: f64, to: f64, ticks: u64) {
        self.from = from;
        self.to = to;
        self.since = Instant::now();
        self.lasts = Duration::from_millis(50).saturating_mul(ticks.try_into().unwrap_or(u32::MAX));
    }

    fn bounds(&self) -> WorldBorder {
        let passed = self.since.elapsed().as_secs_f64();
        let part = if self.lasts.is_zero() {
            1.0
        } else {
            (passed / self.lasts.as_secs_f64()).min(1.0)
        };
        let half = (self.from + (self.to - self.from) * part) / 2.0;
        let limit = |at: f64| at.clamp(-29_999_984.0, 29_999_984.0);
        WorldBorder {
            min_x: limit(self.center[0] - half),
            min_z: limit(self.center[1] - half),
            max_x: limit(self.center[0] + half),
            max_z: limit(self.center[1] + half),
        }
    }

    fn is_moving(&self) -> bool {
        self.since.elapsed() < self.lasts
    }
}

impl Default for Border {
    fn default() -> Self {
        Self {
            center: [0.0; 2],
            from: 59_999_968.0,
            to: 59_999_968.0,
            since: Instant::now(),
            lasts: Duration::ZERO,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn update_border(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&SharedWorld, Option<&mut Border>)>,
    mut commands: Commands,
) {
    for event in packets.read() {
        let Ok((_, border)) = bots.get_mut(event.entity) else {
            continue;
        };
        let mut next = border.as_deref().copied().unwrap_or_default();
        match &*event.packet {
            ClientboundGamePacket::InitializeBorder(packet) => {
                next.center = [packet.new_center_x, packet.new_center_z];
                next.resize(packet.old_size, packet.new_size, packet.lerp_time);
            }
            ClientboundGamePacket::SetBorderCenter(packet) => {
                next.center = [packet.new_center_x, packet.new_center_z];
            }
            ClientboundGamePacket::SetBorderSize(packet) => {
                next.resize(packet.size, packet.size, 0);
            }
            ClientboundGamePacket::SetBorderLerpSize(packet) => {
                next.resize(packet.old_size, packet.new_size, packet.lerp_time);
            }
            _ => continue,
        }
        match border {
            Some(mut border) => *border = next,
            None => {
                commands.entity(event.entity).insert(next);
            }
        }
    }
    for (world, border) in &mut bots {
        if let Some(border) = border
            && (border.is_changed() || border.is_moving())
        {
            world.0.write().border = border.bounds();
        }
    }
}
