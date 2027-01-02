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

use crate::item::ItemKind;
use crate::math::{DVec3, gaussian};
use crate::navigation::{Rotation, can_hit, has_line_of_sight};
use crate::pathfinder::route::Near;
use crate::simulation::Input;
use crate::skills::{Agent, Body, Entity, Hand, Pace, SkillLevel, Task};
use crate::world::{BlockFlag, Region};
use fastrand::Rng;
use std::collections::VecDeque;
use std::sync::Arc;

type IsOpponent = Box<dyn Fn(i32) -> bool + Send>;

/// @agent claude-opus-5-6
pub struct Sparring {
    skill_level: SkillLevel,
    has_old_combat: bool,
    random: Rng,
    is_opponent: IsOpponent,
    target: Option<i32>,
    seen: VecDeque<DVec3>,
    look: Option<Rotation>,
    strafe: i8,
    strafe_until: u64,
    release_until: u64,
    next_click: u64,
    reach: Option<f64>,
    walk_goal: Option<DVec3>,
}

/// @agent claude-opus-5-6
fn has_floor(region: &Region, pos: DVec3) -> bool {
    let feet = pos.floor().as_ivec3();
    (0..=3).any(|drop| {
        !region
            .block_state(feet.with_y(feet.y - drop))
            .is(BlockFlag::Air)
    })
}

impl Sparring {
    pub fn new(
        skill_level: SkillLevel,
        has_old_combat: bool,
        random: Rng,
        is_opponent: impl Fn(i32) -> bool + Send + 'static,
    ) -> Self {
        Self {
            skill_level,
            has_old_combat,
            random,
            is_opponent: Box::new(is_opponent),
            target: None,
            seen: VecDeque::new(),
            look: None,
            strafe: 0,
            strafe_until: 0,
            release_until: 0,
            next_click: 0,
            reach: None,
            walk_goal: None,
        }
    }

    fn aim(&mut self, body: &dyn Body, foe: &Entity) -> Rotation {
        let eye = body.player().eye(body.motion());
        let point = self.seen[0] + DVec3::Y * foe.bounds.size().y * 0.75;
        let mut look = Rotation::towards(eye, point);
        let noise = self.skill_level.noise * 0.5;
        look.y_rot += (gaussian(&mut self.random) * noise) as f32;
        look.x_rot += (gaussian(&mut self.random) * noise) as f32;
        let (from, last) = (body.rotation(), self.look.replace(look));
        last.map_or(from, |last| self.skill_level.turn(from, last, Pace::Aim))
    }

    fn keys(
        &mut self,
        body: &dyn Body,
        region: &Region,
        aim: Rotation,
        distance: f64,
        now: u64,
    ) -> Input {
        if now >= self.strafe_until {
            let strafes = self.random.f64() < self.skill_level.strafe;
            self.strafe = if strafes { self.random.i8(-1..=1) } else { 0 };
            self.strafe_until = now + self.random.u64(10..40);
        }
        let left = if distance < 4.5 { self.strafe } else { 0 };
        let forward = i8::from(now >= self.release_until);
        let (sin, cos) = f64::from(aim.y_rot).to_radians().sin_cos();
        let way = DVec3::new(
            f64::from(left) * cos - f64::from(forward) * sin,
            0.0,
            f64::from(forward) * cos + f64::from(left) * sin,
        );
        let player = body.player();
        let is_safe = !player.on_ground
            || way.length() < 0.1
            || [0.5, 1.2]
                .into_iter()
                .all(|step| has_floor(region, player.pos + way.normalize() * step));
        if !is_safe {
            return Input {
                sneak: true,
                forward: -i8::from(!has_floor(region, player.pos)),
                ..aim.still()
            };
        }
        Input {
            forward,
            left,
            sprint: forward > 0,
            jump: player.horizontal_collision && player.on_ground,
            ..aim.still()
        }
    }

    fn attack(&mut self, body: &mut dyn Body, region: &Region, foe: &Entity, now: u64) {
        let level = self.skill_level;
        let (random, most) = (&mut self.random, body.attack_reach().max);
        let reach = *self
            .reach
            .get_or_insert_with(|| most * level.reach - random.f64() * level.spread);
        let is_ready = match self.has_old_combat {
            true => now >= self.next_click,
            false => f64::from(body.attack_strength()) >= level.strength,
        };
        let eye = body.player().eye(body.motion());
        let view = body.rotation().view();
        if !is_ready || now < self.next_click || !can_hit(region, eye, view, reach, &foe.bounds) {
            return;
        }
        self.reach = None;
        self.next_click = now
            + if self.has_old_combat {
                self.random.u64(2..5)
            } else {
                1
            };
        if self.random.f64() < level.miss {
            return body.swing();
        }
        body.attack(foe.id);
        if self.random.f64() < level.technique {
            self.release_until = now + 2;
        }
    }

    fn heal(&self, body: &mut dyn Body) -> bool {
        if body.is_using_item() {
            return true;
        }
        if body.vitals().health > 8.0 {
            return false;
        }
        [ItemKind::Stew, ItemKind::GoldenApple]
            .into_iter()
            .any(|kind| {
                hold(body, |body, slot| {
                    let is_wanted = body.catalog().kind(body.inventory().get(slot).item) == kind;
                    if is_wanted { 1.0 } else { 0.0 }
                }) && body.use_item(Hand::Main)
            })
    }
}

/// @agent claude-opus-5-6
fn hold(body: &mut dyn Body, worth: impl Fn(&dyn Body, usize) -> f32) -> bool {
    let best = (0..9).rev().max_by(|one, other| {
        let worth = |slot: &usize| worth(body, *slot);
        worth(one).total_cmp(&worth(other))
    });
    let best = best.filter(|slot| worth(body, *slot) > 0.0);
    if let Some(slot) = best {
        body.select(slot);
    }
    best.is_some()
}

impl Task for Sparring {
    fn tick(&mut self, agent: &Agent) {
        if agent.is_busy() {
            return;
        }
        let (pos, now) = (agent.player().pos, agent.ticks());
        let foe = agent.read(|body| {
            let foes = body
                .entities()
                .iter()
                .filter(|entity| entity.living.is_some() && (self.is_opponent)(entity.id));
            let distance = |entity: &&Entity| entity.pos.distance_squared(pos);
            foes.min_by(|one, other| distance(one).total_cmp(&distance(other)))
                .cloned()
        });
        let Some(foe) = foe else {
            return;
        };
        if self.target != Some(foe.id) {
            self.target = Some(foe.id);
            self.seen.clear();
        }
        self.seen.push_back(foe.pos);
        if self.seen.len() > 3 {
            self.seen.pop_front();
        }
        let terrain = agent.terrain();
        let region = terrain.region();
        let (aim, is_healing) = agent.act(|body| (self.aim(body, &foe), self.heal(body)));
        if is_healing {
            return agent.press(aim.still());
        }
        let (distance, can_see) = agent.act(|body| {
            hold(body, |body, slot| {
                let facts = body.catalog().facts(body.inventory().get(slot).item);
                facts.map_or(0.0, |facts| facts.attack_damage)
            });
            let way = foe.pos - pos;
            let eye = body.player().eye(body.motion());
            let foe_eye = foe.pos + DVec3::Y * (foe.bounds.size().y * 0.9);
            (way.x.hypot(way.z), has_line_of_sight(region, eye, foe_eye))
        });
        if distance > 8.0 || !can_see {
            let is_walking = self
                .walk_goal
                .is_some_and(|goal| goal.distance(foe.pos) < 1.0);
            if !is_walking || agent.navigator(|navigator| navigator.is_done()) {
                let goal = Near {
                    center: foe.pos,
                    radius: 2.0,
                };
                agent.start_walk(Arc::new(goal), None);
                self.walk_goal = Some(foe.pos);
            }
            return;
        }
        self.walk_goal = None;
        let keys = agent.act(|body| {
            let keys = self.keys(body, region, aim, distance, now);
            body.press(&keys);
            self.attack(body, region, &foe, now);
            keys
        });
        agent.press(keys);
    }
}
