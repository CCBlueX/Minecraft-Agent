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

use azalea::core::aabb::Aabb;
use azalea::core::position::{BlockPos, Vec3};
use azalea::ecs::prelude::*;
use azalea::entity::dimensions::EntityDimensions;
use azalea::entity::{LookDirection, Position, view_vector};
use azalea::movement::LastSentLookDirection;
use azalea::packet::game::SendGamePacketEvent;
use azalea::player::GameProfileComponent;
use azalea::protocol::packets::game::ServerboundGamePacket;
use parking_lot::Mutex;
use std::collections::BTreeMap;
use std::time::{Duration, Instant};

static SEEN: Mutex<BTreeMap<String, Instant>> = Mutex::new(BTreeMap::new());
static UNSEEN: Mutex<BTreeMap<String, Instant>> = Mutex::new(BTreeMap::new());

/// @agent claude-opus-5-6
#[derive(Component)]
pub(super) struct Click {
    eye: Vec3,
    pos: BlockPos,
}

/// @agent claude-opus-5-6
pub(super) fn note_click(
    event: On<SendGamePacketEvent>,
    bots: Query<(&Position, &EntityDimensions)>,
    mut commands: Commands,
) {
    if let ServerboundGamePacket::UseItemOn(packet) = &event.packet
        && let Ok((position, dimensions)) = bots.get(event.sent_by)
    {
        let eye = position.up(f64::from(dimensions.eye_height));
        let pos = packet.block_hit.block_pos;
        commands.entity(event.sent_by).insert(Click { eye, pos });
    }
}

/// @agent claude-opus-5-6
pub(super) fn check_clicks(
    bots: Query<(
        Entity,
        &GameProfileComponent,
        &Click,
        &LastSentLookDirection,
    )>,
    mut commands: Commands,
) {
    for (bot, profile, click, sent) in &bots {
        let view = view_vector(LookDirection::new(sent.y_rot, sent.x_rot));
        let block = Aabb::of_size(click.pos.center(), 1.0, 1.0, 1.0);
        let is_seen = block.clip(click.eye, click.eye + view * 5.0).is_some();
        let clicks = if is_seen { &SEEN } else { &UNSEEN };
        clicks.lock().insert(profile.name.clone(), Instant::now());
        commands.entity(bot).remove::<Click>();
    }
}

/// @agent claude-opus-5-6
pub(super) fn follows_seen_click(alert: &str) -> bool {
    let Some((start, end)) = alert.split_once(" failed ") else {
        return false;
    };
    let name = start.rsplit(' ').next().unwrap_or_default();
    let is_recent = |clicks: &Mutex<BTreeMap<String, Instant>>| {
        let clicks = clicks.lock();
        let time = clicks.get(name);
        time.is_some_and(|time| time.elapsed() < Duration::from_secs(1))
    };
    end.starts_with("RotationPlace ") && is_recent(&SEEN) && !is_recent(&UNSEEN)
}
