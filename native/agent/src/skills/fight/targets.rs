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

use super::Rules;
use super::opponent::Opponent;
use crate::math::DVec3;
use crate::navigation::has_line_of_sight;
use crate::skills::{Body, Entity};
use crate::world::Region;
use smallvec::SmallVec;

type IsOpponent = Box<dyn Fn(&Entity) -> bool + Send>;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Trail {
    id: i32,
    tick: u64,
    places: [DVec3; 3],
}

/// From LiquidBounce: [Opponents.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Opponents.kt#L75-L196)
/// @agent claude-opus-5-6
#[derive(Default)]
pub(super) struct Targets {
    pub(super) engaged: Option<i32>,
    pub(super) ended: Option<(i32, bool)>,
    pub(super) is_opponent: Option<IsOpponent>,
    attacker: Option<(i32, u64)>,
    hurt_time: u8,
    quiet_since: u64,
    bold_until: u64,
    trails: Vec<Trail>,
}

impl Targets {
    pub(super) fn find(
        &mut self,
        body: &dyn Body,
        region: &Region,
        rules: &Rules,
        current: Option<i32>,
        tick: u64,
    ) -> Option<i32> {
        self.watch_attacker(body, rules, tick);
        let pos = body.player().pos;
        let eye = body.player().eye(body.motion());
        let farthest = rules.range * 1.5;
        let living = |id: i32| {
            let mut entities = body.entities().iter();
            let entity = entities.find(|entity| entity.id == id && is_alive(entity));
            entity.filter(|entity| entity.pos.distance(pos) <= farthest)
        };
        if let Some(engaged) = self.engaged {
            let mut entities = body.entities().iter();
            if entities.all(|entity| entity.id != engaged) {
                self.give_up();
            }
            return self.engaged;
        }
        let in_area = |entity: &&Entity| rules.is_inside(entity.pos);
        let attacker = self.attacker.filter(|_| rules.retaliates);
        let hitter = attacker.and_then(|(id, _)| living(id)).filter(in_area);
        let is_fresh = attacker.is_some_and(|(_, at)| tick - at <= 40);
        let Some(is_opponent) = self
            .is_opponent
            .as_ref()
            .filter(|_| rules.hunts && !is_fresh)
        else {
            return hitter.map(|hitter| hitter.id);
        };
        let distance = |entity: &Entity| entity.pos.distance(pos);
        let near = body.entities().iter().filter(|entity| {
            is_alive(entity)
                && entity.pos.distance(pos) <= rules.range
                && rules.is_inside(entity.pos)
                && is_opponent(entity)
                && has_line_of_sight(
                    region,
                    eye,
                    entity.pos + DVec3::Y * (entity.bounds.size().y * 0.9),
                )
        });
        let nearest = near.min_by(|one, other| distance(one).total_cmp(&distance(other)));
        let kept = current
            .and_then(living)
            .filter(in_area)
            .filter(|kept| nearest.is_none_or(|nearest| distance(kept) <= distance(nearest) + 2.0));
        kept.or(nearest).or(hitter).map(|entity| entity.id)
    }

    pub(super) fn watch_engaged(&mut self, body: &dyn Body) {
        let mut entities = body.entities().iter();
        let fallen = entities.find(|entity| Some(entity.id) == self.engaged && !is_alive(entity));
        if let Some(fallen) = fallen {
            self.ended = Some((fallen.id, true));
            self.engaged = None;
        }
    }

    pub(super) fn give_up(&mut self) {
        if let Some(engaged) = self.engaged.take() {
            self.ended = Some((engaged, false));
        }
    }

    fn watch_attacker(&mut self, body: &dyn Body, rules: &Rules, tick: u64) {
        let vitals = body.vitals();
        let was_hurt = vitals.hurt_time > self.hurt_time;
        self.hurt_time = vitals.hurt_time;
        if let Some(attacker) = vitals
            .last_hurt_by
            .filter(|id| was_hurt && *id != body.id())
        {
            self.attacker = Some((attacker, tick));
        }
        let is_over = |(_, at): &(i32, u64)| tick - at > 200;
        if !rules.retaliates || self.attacker.as_ref().is_some_and(is_over) {
            self.attacker = None;
        }
    }

    pub(super) fn around(
        &mut self,
        body: &dyn Body,
        eye: DVec3,
        target: Option<i32>,
        tick: u64,
    ) -> Option<(Opponent, SmallVec<[Opponent; 8]>)> {
        let target = target?;
        let pos = body.player().pos;
        let mut found = None;
        let mut others = SmallVec::new();
        let mut is_quiet = body.vitals().hurt_time == 0;
        for entity in body.entities() {
            let is_target = entity.id == target;
            let is_near = entity.pos.distance(pos) <= 11.0;
            if !is_target && !(is_near && is_alive(entity) && self.fights(entity)) {
                continue;
            }
            is_quiet &= !is_target || entity.living.as_ref().is_some_and(|foe| foe.hurt_time == 0);
            let motion = self.motion(entity, tick);
            let opponent = Opponent::new(entity, body.catalog(), motion, eye);
            if is_target {
                found = opponent;
            } else if others.len() < 8 {
                others.extend(opponent.filter(|other| other.faces(eye, 60.0)));
            }
        }
        self.trails.retain(|trail| trail.tick == tick);
        if !is_quiet {
            self.quiet_since = tick;
        } else if tick - self.quiet_since > 200 {
            self.bold_until = tick + 200;
        }
        if self.is_bold(tick) {
            others.clear();
        }
        found.map(|found| (found, others))
    }

    pub(super) fn is_bold(&self, tick: u64) -> bool {
        tick < self.bold_until
    }

    fn fights(&self, entity: &Entity) -> bool {
        let is_opponent = self.is_opponent.as_ref();
        self.attacker.is_some_and(|(id, _)| id == entity.id)
            || is_opponent.is_some_and(|is_opponent| is_opponent(entity))
    }

    fn motion(&mut self, entity: &Entity, tick: u64) -> DVec3 {
        let mut trails = self.trails.iter_mut();
        let Some(trail) = trails.find(|trail| trail.id == entity.id) else {
            self.trails.push(Trail {
                id: entity.id,
                tick,
                places: [entity.pos; 3],
            });
            return DVec3::ZERO;
        };
        trail.tick = tick;
        trail.places.rotate_right(1);
        trail.places[0] = entity.pos;
        (trail.places[0] - trail.places[2]) / 2.0
    }
}

/// @agent claude-opus-5-6
fn is_alive(entity: &Entity) -> bool {
    let living = entity.living.as_ref();
    living.is_some_and(|living| living.health > 0.0)
}
