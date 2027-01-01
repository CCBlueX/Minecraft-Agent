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

use super::{Arena, Ground, kit};
use crate::item::{Effect, EffectKind, ItemKind};
use crate::math::{DVec3, gaussian};
use crate::navigation::{Rotation, clip};
use crate::skills::Entity;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Flight {
    id: i32,
    kind: ItemKind,
    owner: usize,
    pos: DVec3,
    delta_movement: DVec3,
    ticks: u32,
    is_critical: bool,
    effects: Option<Arc<[Effect]>>,
}

impl Flight {
    pub(super) fn seen(&self) -> Entity {
        let name = match self.kind {
            ItemKind::Arrow => "arrow",
            ItemKind::FishingRod => "fishing_bobber",
            ItemKind::EnderPearl => "ender_pearl",
            ItemKind::Snowball => "snowball",
            ItemKind::SplashPotion => "splash_potion",
            _ => "wind_charge",
        };
        let mut entity = kit::entity(self.id, name, self.pos, self.delta_movement, 0.25, 0.25);
        entity.owner = Some(self.owner as i32);
        entity
    }

    fn drag(&self) -> (f64, f64) {
        match self.kind {
            ItemKind::Arrow | ItemKind::SplashPotion => (0.05, 0.99),
            ItemKind::FishingRod => (0.03, 0.92),
            ItemKind::WindCharge => (0.0, 1.0),
            _ => (0.03, 0.99),
        }
    }
}

impl Arena {
    pub(super) fn shoot(&mut self, shooter: usize, aim: Rotation, drawn: u32) {
        let pull = f64::from(drawn) / 20.0;
        let power = ((pull * pull + pull * 2.0) / 3.0).min(1.0);
        let has_arrow = self.fighter(shooter, |fighter| {
            let arrow = fighter.inventory.slot_of(&[kit::item("arrow")]);
            arrow
                .filter(|_| power >= 0.1)
                .map(|slot| fighter.shrink(slot))
                .is_some()
        });
        if has_arrow {
            self.launch(shooter, aim, ItemKind::Arrow, 3.0 * power, None);
            self.flights
                .last_mut()
                .expect("the arrow flies")
                .is_critical = power >= 1.0;
        }
    }

    pub(super) fn throw(
        &mut self,
        thrower: usize,
        mut aim: Rotation,
        kind: ItemKind,
        effects: Option<Arc<[Effect]>>,
    ) {
        if kind == ItemKind::FishingRod {
            let count = self.flights.len();
            self.flights
                .retain(|flight| flight.kind != kind || flight.owner != thrower);
            if self.flights.len() < count {
                return;
            }
        }
        let speed = match kind {
            ItemKind::FishingRod => 1.1,
            ItemKind::SplashPotion => 0.5,
            _ => 1.5,
        };
        if kind == ItemKind::SplashPotion {
            aim.x_rot -= 20.0;
        }
        self.launch(thrower, aim, kind, speed, effects);
    }

    fn launch(
        &mut self,
        owner: usize,
        aim: Rotation,
        kind: ItemKind,
        speed: f64,
        effects: Option<Arc<[Effect]>>,
    ) {
        let id = self.new_id();
        let spread = match kind {
            ItemKind::EnderPearl => 0.0075,
            _ => 0.0172275,
        };
        let (pos, delta_movement) = self.fighter(owner, |fighter| {
            let noise = [(); 3].map(|()| gaussian(&mut fighter.random) * spread);
            let mut carried = fighter.player.delta_movement;
            if fighter.player.on_ground {
                carried.y = 0.0;
            }
            let motion = (aim.view() + DVec3::from_array(noise)) * speed + carried;
            (fighter.eye() - DVec3::Y * 0.1, motion)
        });
        self.flights.push(Flight {
            id,
            kind,
            owner,
            pos,
            delta_movement,
            ticks: 0,
            is_critical: false,
            effects,
        });
    }

    pub(super) fn tick_flights(&mut self) {
        let flights = std::mem::take(&mut self.flights);
        for flight in flights {
            if let Some(flight) = self.advance(flight) {
                self.flights.push(flight);
            }
        }
    }

    fn advance(&mut self, mut flight: Flight) -> Option<Flight> {
        if flight.pos.y < f64::from(Ground::FLOOR - 24) || !self.is_alive(flight.owner) {
            return None;
        }
        let from = flight.pos;
        let to = from + flight.delta_movement;
        let block = clip(self.terrain.region(), from, to);
        let end = block.map_or(to, |hit| hit.point);
        let hits = (0..self.agents.len()).filter_map(|index| {
            let can_hit = self.is_alive(index) && (index != flight.owner || flight.ticks > 5);
            let bounds = self.fighter(index, |fighter| fighter.bounds());
            let point = bounds.inflate(DVec3::splat(0.3)).clip(from, end);
            point.filter(|_| can_hit).map(|point| (index, point))
        });
        let hit = hits.min_by(|(_, one), (_, other)| {
            from.distance_squared(*one)
                .total_cmp(&from.distance_squared(*other))
        });
        flight.ticks += 1;
        if let Some((index, point)) = hit {
            flight.pos = point;
            self.land(&flight, point, Some(index));
            return None;
        }
        if block.is_some() {
            self.land(&flight, end, None);
            return None;
        }
        let (gravity, drag) = flight.drag();
        flight.pos = end;
        flight.delta_movement = flight.delta_movement * drag - DVec3::Y * gravity;
        Some(flight)
    }

    fn land(&mut self, flight: &Flight, at: DVec3, hit: Option<usize>) {
        let owner = flight.owner;
        let is_old = self.scenario.kit.has_old_combat;
        let from = at - flight.delta_movement;
        match flight.kind {
            ItemKind::Arrow => {
                let Some(hit) = hit else {
                    return;
                };
                let damage = (flight.delta_movement.length() * 2.0).ceil();
                let extra = self.fighter(owner, |fighter| match flight.is_critical {
                    true => fighter.random.u32(..(damage / 2.0) as u32 + 2),
                    false => 0,
                });
                let damage = damage + f64::from(extra);
                self.hurt(hit, damage, Some(owner), Some(from), true);
            }
            ItemKind::FishingRod if is_old => {
                if let Some(hit) = hit {
                    let pos = self.fighter(owner, |fighter| fighter.player.pos);
                    self.hurt(hit, 0.0, Some(owner), Some(pos), true);
                }
            }
            ItemKind::Snowball if is_old => {
                if let Some(hit) = hit {
                    self.hurt(hit, 0.0, Some(owner), Some(from), true);
                }
            }
            ItemKind::EnderPearl => {
                self.fighter(owner, |fighter| fighter.teleport(flight.pos));
                self.hurt(owner, 5.0, None, None, false);
            }
            ItemKind::SplashPotion => self.splash(flight, at, hit),
            ItemKind::WindCharge => {
                if let Some(hit) = hit.filter(|hit| *hit != owner) {
                    let pos = self.fighter(owner, |fighter| fighter.player.pos);
                    self.hurt(hit, 1.0, Some(owner), Some(pos), true);
                }
                for near in 0..self.agents.len() {
                    let pos = self.fighter(near, |fighter| fighter.player.pos);
                    let distance = pos.distance(at) / 2.4;
                    if !self.is_alive(near) || distance > 1.0 {
                        continue;
                    }
                    self.push(near, at, (1.0 - distance) * 1.22);
                    if near == owner {
                        self.fighter(near, |fighter| fighter.has_soft_landing = true);
                    }
                }
            }
            _ => {}
        }
    }

    fn splash(&self, flight: &Flight, at: DVec3, direct: Option<usize>) {
        for index in 0..self.agents.len() {
            if !self.is_alive(index) {
                continue;
            }
            self.fighter(index, |fighter| {
                let distance = fighter.player.pos.distance(at);
                if distance >= 4.0 {
                    return;
                }
                let share = match direct == Some(index) {
                    true => 1.0,
                    false => 1.0 - distance / 4.0,
                };
                for effect in flight.effects.iter().flat_map(|effects| effects.iter()) {
                    if effect.kind == EffectKind::InstantHealth {
                        fighter.heal((share * f64::from(4 << effect.amplifier)) as f32);
                        continue;
                    }
                    let duration = (share * f64::from(effect.duration)) as u32;
                    if duration > 0 {
                        fighter.add_effect(Effect {
                            duration,
                            ..*effect
                        });
                    }
                }
            });
        }
    }
}
