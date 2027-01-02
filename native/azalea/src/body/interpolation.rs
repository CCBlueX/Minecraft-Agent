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

use crate::vec::{dvec3, vec3};
use azalea::ecs::prelude::*;
use azalea::entity::vec_delta_codec::VecDeltaCodec;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::common::movements::RelativeMovements;
use azalea::protocol::packets::game::c_entity_position_sync::PositionPath;
use azalea::protocol::packets::game::c_move_entity_pos_rot::VecDelta;
use azalea::protocol::packets::game::{
    ClientboundAddEntity, ClientboundGamePacket, ClientboundTeleportEntity,
};
use azalea::registry::builtin::EntityKind;
use minecraft_agent::math::DVec3;
use rustc_hash::FxHashMap;
use std::collections::VecDeque;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Step {
    pos: DVec3,
    weight: f32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Interpolation {
    codec: VecDeltaCodec,
    pos: DVec3,
    target: DVec3,
    steps: VecDeque<Step>,
    remaining_ticks: f32,
    total_weight: f32,
    ticks: u8,
    update_interval: u8,
}

impl Interpolation {
    fn new(packet: &ClientboundAddEntity) -> Self {
        let (ticks, update_interval) = match packet.entity_type {
            EntityKind::Player => (3, 2),
            EntityKind::Allay | EntityKind::Mannequin => (2, 2),
            _ => (3, 3),
        };
        let pos = dvec3(packet.position);
        Self {
            codec: VecDeltaCodec::new(packet.position),
            pos,
            target: pos,
            steps: VecDeque::new(),
            remaining_ticks: 0.0,
            total_weight: 0.0,
            ticks,
            update_interval,
        }
    }

    pub fn pos(&self) -> DVec3 {
        self.pos
    }

    fn stop(&mut self) {
        self.steps.clear();
        self.remaining_ticks = 0.0;
        self.total_weight = 0.0;
    }

    fn add_step(&mut self, pos: DVec3, weight: f32) {
        self.steps.push_back(Step { pos, weight });
        self.total_weight += weight;
    }

    fn move_to(&mut self, path: &PositionPath) {
        let end = dvec3(path.end_position());
        let is_active = self.remaining_ticks > 0.0;
        if is_active && self.target == end {
            return;
        }
        let interval = f32::from(self.update_interval);
        match path {
            PositionPath::Stepped {
                steps,
                start_immediately,
            } => {
                if *start_immediately {
                    self.stop();
                }
                if self.target == end {
                    self.add_step(end, interval);
                } else {
                    for step in steps {
                        self.add_step(dvec3(step.pos), step.tick_offset as f32);
                    }
                }
            }
            PositionPath::Linear(_) => self.add_step(end, interval),
        }
        self.target = end;
        self.remaining_ticks = f32::from(self.ticks);
    }

    fn synchronize(&mut self, path: &PositionPath) {
        let end = path.end_position();
        self.codec.set_base(end);
        if self.pos.distance_squared(dvec3(end)) > 4096.0 {
            self.stop();
            self.pos = dvec3(end);
        } else {
            self.move_to(path);
        }
    }

    fn shift(&mut self, delta: &VecDelta) {
        let path = delta.decode(&self.codec);
        self.codec.set_base(path.end_position());
        self.move_to(&path);
    }

    fn teleport(&mut self, packet: &ClientboundTeleportEntity) {
        let RelativeMovements { x, y, z, .. } = packet.relative;
        let base = self.pos * DVec3::new(f64::from(x), f64::from(y), f64::from(z));
        let pos = base + dvec3(packet.change.pos);
        if self.pos.distance_squared(pos) > 4096.0 {
            self.pos = pos;
        } else {
            self.move_to(&PositionPath::Linear(vec3(pos)));
        }
    }

    fn tick(&mut self) {
        if self.remaining_ticks <= 0.0 {
            return;
        }
        let mut advance = self.total_weight / self.remaining_ticks;
        self.total_weight -= advance;
        self.remaining_ticks -= 1.0;
        while let Some(step) = self.steps.front_mut() {
            if advance < step.weight {
                let part = advance / step.weight;
                self.pos += (step.pos - self.pos) * f64::from(part);
                step.weight -= advance;
                return;
            }
            advance -= step.weight;
            self.pos = step.pos;
            self.steps.pop_front();
        }
        self.stop();
    }
}

/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Interpolations(FxHashMap<i32, Interpolation>);

impl Interpolations {
    pub fn pos(&self, id: i32) -> Option<DVec3> {
        self.0.get(&id).map(Interpolation::pos)
    }

    pub fn update_interval(&self, id: i32) -> Option<u8> {
        self.0.get(&id).map(|seen| seen.update_interval)
    }

    fn read(&mut self, packet: &ClientboundGamePacket) {
        let mut change = |id: i32, change: &dyn Fn(&mut Interpolation)| {
            if let Some(seen) = self.0.get_mut(&id) {
                change(seen);
            }
        };
        match packet {
            ClientboundGamePacket::AddEntity(packet) => {
                self.0.insert(packet.id.0, Interpolation::new(packet));
            }
            ClientboundGamePacket::MoveEntityPos(packet) => {
                change(packet.entity_id.0, &|seen| seen.shift(&packet.delta));
            }
            ClientboundGamePacket::MoveEntityPosRot(packet) => {
                change(packet.entity_id.0, &|seen| seen.shift(&packet.delta));
            }
            ClientboundGamePacket::EntityPositionSync(packet) => {
                change(packet.id.0, &|seen| seen.synchronize(&packet.position));
            }
            ClientboundGamePacket::TeleportEntity(packet) => {
                change(packet.id.0, &|seen| seen.teleport(packet));
            }
            ClientboundGamePacket::RemoveEntities(packet) => {
                for id in &packet.entity_ids {
                    self.0.remove(&id.0);
                }
            }
            ClientboundGamePacket::Login(_) | ClientboundGamePacket::Respawn(_) => self.0.clear(),
            _ => {}
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn update_interpolations(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<&mut Interpolations>,
) {
    for event in packets.read() {
        if let Ok(mut interpolations) = bots.get_mut(event.entity) {
            interpolations.read(&event.packet);
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn tick_interpolations(mut bots: Query<&mut Interpolations>) {
    for mut interpolations in &mut bots {
        interpolations.0.values_mut().for_each(Interpolation::tick);
    }
}
