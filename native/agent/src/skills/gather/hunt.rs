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

use crate::item::Item;
use crate::math::DVec3;
use crate::navigation::Rotation;
use crate::pathfinder::route::{Goal, Near};
use crate::simulation::Input;
use crate::skills::obstacle::Obstacle;
use crate::skills::{Agent, Entity};
use crate::tick::{next_tick, wait_ticks, within};
use rustc_hash::FxHashSet;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Prey {
    pub name: &'static str,
    pub wool_color: Option<u8>,
}

const COLORS: [&str; 16] = [
    "white",
    "orange",
    "magenta",
    "light_blue",
    "yellow",
    "lime",
    "pink",
    "gray",
    "light_gray",
    "cyan",
    "purple",
    "blue",
    "brown",
    "green",
    "red",
    "black",
];

impl Prey {
    pub fn with(drop: &str) -> Option<Self> {
        let animal = |name| Self {
            name,
            wool_color: None,
        };
        if let Some(color) = drop.strip_suffix("_wool") {
            let color = COLORS.iter().position(|name| *name == color)?;
            return Some(Self {
                wool_color: Some(color as u8),
                ..animal("sheep")
            });
        }
        Some(animal(match drop {
            "beef" | "leather" => "cow",
            "porkchop" => "pig",
            "mutton" => "sheep",
            "chicken" | "feather" => "chicken",
            _ => return None,
        }))
    }

    pub fn is(&self, name: &str, entity: &Entity) -> bool {
        let Some(living) = &entity.living else {
            return false;
        };
        let has_wool = self
            .wool_color
            .is_none_or(|color| living.wool_color.unwrap_or(0) == color && !living.is_sheared);
        name == self.name && has_wool && !living.is_baby && !entity.has_custom_name
    }
}

impl Agent {
    pub async fn hunt(&self, prey: Prey, drop: Item, count: u32) -> Result<(), Obstacle> {
        let drops = [drop];
        let wanted = self.read(|body| body.inventory().count(&drops)) + count;
        let mut skipped = FxHashSet::default();
        let mut failures = 0;
        while !self.has(&drops, wanted) {
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            let Some(target) = self.nearest_prey(prey, &skipped) else {
                failures += 1;
                if failures > 12 {
                    return Err(Obstacle::NoPrey(prey.name));
                }
                self.explore().await;
                continue;
            };
            if within(600, self.chase(target.id)).await.is_none() {
                skipped.insert(target.id);
                continue;
            }
            wait_ticks(25).await;
            self.pick_up(&drops, 8.0).await;
        }
        Ok(())
    }

    pub(in crate::skills) fn nearest_prey(
        &self,
        prey: Prey,
        skipped: &FxHashSet<i32>,
    ) -> Option<Entity> {
        let pos = self.player().pos;
        self.read(|body| {
            let all = body.entities().iter().filter(|entity| {
                let name = body.catalog().entity_name(entity.kind);
                prey.is(name, entity) && !skipped.contains(&entity.id)
            });
            all.min_by(|one, other| one.distance_to(pos).total_cmp(&other.distance_to(pos)))
                .cloned()
        })
    }

    pub(in crate::skills) fn entity(&self, id: i32) -> Option<Entity> {
        self.read(|body| {
            body.entities()
                .iter()
                .find(|entity| entity.id == id)
                .cloned()
        })
    }

    pub(in crate::skills) async fn chase(&self, id: i32) {
        let mut seen_at: Option<DVec3> = None;
        let mut walk = None;
        while let Some(target) = self.entity(id) {
            if target
                .living
                .as_ref()
                .is_some_and(|living| living.health <= 0.0)
            {
                break;
            }
            let eye = self.eye();
            let nearest = eye.clamp(target.bounds.min, target.bounds.max);
            let (distance, reach) = (eye.distance(nearest), self.read(|body| body.attack_reach()));
            if distance < reach.max - 0.2 {
                walk = None;
                self.stop_walking();
                let forward = if distance < reach.min { -1 } else { 0 };
                let still = Rotation::towards(eye, nearest).still();
                self.press(Input { forward, ..still });
                self.act(|body| {
                    if forward == 0 && body.attack_strength() >= 0.95 {
                        body.attack(id);
                    }
                });
            } else if walk.is_none_or(|walk| self.ending_of(walk).is_some())
                || seen_at.is_none_or(|seen_at| seen_at.distance(target.pos) > 1.5)
            {
                let near = Near {
                    center: target.pos,
                    radius: (reach.max - 1.2).max(1.0),
                };
                if !near.is_goal(self.feet()) {
                    walk = Some(self.start_walk(Arc::new(near), Some(self.digging())));
                    seen_at = Some(target.pos);
                }
            }
            next_tick().await;
        }
        self.stop_walking();
    }
}
