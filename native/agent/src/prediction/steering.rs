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

use super::Kinematics;
use super::rollout::Rollout;
use crate::math::{DVec3, floor, right_of};
use crate::world::Region;

/// From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L347-L379)
/// @agent claude-opus-5-6
fn best_way(
    heading: DVec3,
    look: DVec3,
    turns: [f64; 3],
    weights: [f64; 2],
    is_open: impl Fn(DVec3) -> bool,
) -> Option<DVec3> {
    let mut best: Option<(f64, DVec3)> = None;
    for turn in turns.into_iter().flat_map(|turn| [-turn, turn]) {
        let (sin, cos) = turn.to_radians().sin_cos();
        let way = heading * cos + right_of(heading) * sin;
        let score = way.dot(look) * weights[0] + cos * weights[1];
        if best.is_none_or(|(most, _)| score > most) && is_open(way) {
            best = Some((score, way));
        }
    }
    best.map(|(_, way)| way)
}

impl Rollout {
    /// From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L32-L77)
    pub fn avoid_dead_end(&mut self, region: &Region, kinematics: &Kinematics) {
        let is_heading = self.speed() > 0.1 && kinematics.alignment() > 0.35;
        if !self.on_ground || kinematics.is_bridging() || !is_heading {
            return;
        }
        let (pos, heading) = (self.pos, self.heading());
        if self.size.is_open(region, pos + heading * 1.6, 2.5, 1.15) {
            return;
        }
        let look = kinematics.look();
        let way = best_way(heading, look, [30.0, 55.0, 85.0], [0.65, 0.45], |way| {
            self.size.is_open(region, pos + way * 1.6, 2.0, 1.0)
        });
        match way {
            Some(way) => self.turn_to(heading.lerp(way, 0.26), 1.0),
            None => self.brake(0.72),
        }
    }

    /// From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L79-L116)
    pub fn move_across(&mut self, region: &Region, kinematics: &Kinematics) {
        let (speed, alignment) = (self.speed(), kinematics.alignment());
        let is_walking = self.on_ground && !kinematics.is_bridging();
        let mut next = self.pos + self.motion.with_y(0.0);
        if is_walking && speed > 0.08 {
            next += self.drift_to_middle(region, next);
        }
        if is_walking && speed > 0.14 && alignment > 0.45 {
            self.jump_up_ahead(region);
        }
        if self.size.collides(region, next) {
            self.climb_or_slide(region, next, alignment);
        } else if is_walking && self.on_ground && speed > 0.04 {
            self.walk(region, kinematics, next);
        } else {
            self.pos = next;
            if kinematics.is_bridging() {
                self.land(next.y);
            }
        }
    }

    /// From LiquidBounce: [AutoBowMotionCollision.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionCollision.kt#L118-L176)
    pub fn move_in_air(&mut self, region: &Region, kinematics: &Kinematics) {
        let next = self.pos.y + self.motion.y;
        if self.motion.y > 0.0 && self.size.collides(region, self.pos.with_y(next)) {
            self.motion.y = 0.0;
            return;
        }
        let has_landed = self.motion.y <= 0.0
            && (self.lands(region, next) || self.stays_on_ground(region, kinematics, next));
        if !has_landed {
            self.fall_to(next);
        }
    }

    fn lands(&mut self, region: &Region, next: f64) -> bool {
        let floor = self
            .size
            .floor_below(region, self.pos, (0.15 - self.motion.y).max(0.4), 0.1);
        let floor = floor.filter(|floor| next <= floor + 0.02);
        if let Some(floor) = floor {
            self.land(floor);
        }
        floor.is_some()
    }

    fn stays_on_ground(&mut self, region: &Region, kinematics: &Kinematics, next: f64) -> bool {
        let sample = &kinematics.sample;
        let is_falling_deep = !sample.on_ground && kinematics.momentum.delta.y < -0.32;
        let is_over_void = !is_falling_deep
            && next <= sample.pos.y + 0.05
            && self.size.floor_below(region, self.pos, 4.5, 0.1).is_none();
        if !is_over_void {
            return false;
        }
        let around = self.pos.with_y(sample.pos.y + 0.3);
        let floor = self.size.floor_around(region, around, 0.9, 0.25);
        if let Some(floor) = floor {
            self.pos = floor;
            self.land(floor.y);
        }
        floor.is_some()
    }

    fn drift_to_middle(&self, region: &Region, next: DVec3) -> DVec3 {
        let left = right_of(self.motion);
        let has_floor = |aside: f64| {
            self.size
                .floor_below(region, next + left * aside, 2.0, 0.6)
                .is_some()
        };
        if has_floor(1.0)
            || has_floor(-1.0)
            || self.size.floor_below(region, next, 1.5, 0.6).is_none()
        {
            return DVec3::ZERO;
        }
        let middle = |at: f64| f64::from(floor(at)) + 0.5 - at;
        let off = DVec3::new(middle(next.x), 0.0, middle(next.z)).dot(left);
        left * off * 0.35
    }

    fn jump_up_ahead(&mut self, region: &Region) {
        let ahead = self.pos + self.heading() * 0.75;
        if !self.size.collides(region, ahead) {
            return;
        }
        let (least, most) = (self.ascent.step_height + 0.02, self.ascent.max_rise());
        let from = ahead + DVec3::Y * 0.55;
        let top = self.size.floor_below(region, from, 0.6, most - 0.5);
        let is_step = |top: &f64| {
            (least..=most).contains(&(top - self.pos.y))
                && !self.size.collides(region, ahead.with_y(*top))
        };
        if top.as_ref().is_some_and(is_step) {
            self.jump();
        }
    }

    fn walk(&mut self, region: &Region, kinematics: &Kinematics, next: DVec3) {
        let step = self.ascent.step_height + 0.02;
        let Some(floor) = self.size.floor_below(region, next, 2.5, step + 0.03) else {
            return self.leap_or_turn(region, kinematics, next);
        };
        self.pos = next;
        if floor < next.y - step {
            self.on_ground = false;
        } else if floor <= next.y + step {
            self.land(floor);
        }
    }

    fn climb_or_slide(&mut self, region: &Region, next: DVec3, alignment: f64) {
        let (step, most) = (self.ascent.step_height + 0.02, self.ascent.max_rise());
        let from = next + DVec3::Y * 0.55;
        let highest = (most - 0.6).max(step - 0.55);
        let top = self.size.floor_below(region, from, 0.6, highest);
        let top = top.filter(|top| !self.size.collides(region, next.with_y(*top)));
        match top.map(|top| (top, top - self.pos.y)) {
            Some((top, rise)) if rise <= step => {
                self.pos = next;
                self.land(top);
            }
            Some((top, rise)) if rise <= most && alignment > 0.25 => {
                if self.on_ground {
                    self.jump();
                }
                self.pos = next.with_y(top.min(self.pos.y + self.motion.y.max(0.3)));
            }
            _ => self.slide(region, next),
        }
    }

    fn slide(&mut self, region: &Region, next: DVec3) {
        let along_x = DVec3::new(next.x, self.pos.y, self.pos.z);
        let along_z = DVec3::new(self.pos.x, self.pos.y, next.z);
        match [along_x, along_z].map(|pos| !self.size.collides(region, pos)) {
            [true, false] => {
                self.pos = along_x;
                self.motion *= DVec3::new(0.75, 1.0, 0.0);
            }
            [false, true] => {
                self.pos = along_z;
                self.motion *= DVec3::new(0.0, 1.0, 0.75);
            }
            _ => self.brake(0.2),
        }
    }

    fn leap_or_turn(&mut self, region: &Region, kinematics: &Kinematics, next: DVec3) {
        let (pos, speed, heading) = (self.pos, self.speed(), self.heading());
        let has_landing = |blocks: i32| {
            let ahead = pos + heading * f64::from(blocks) + DVec3::Y * 0.5;
            self.size.floor_below(region, ahead, 2.5, 0.6).is_some()
        };
        if speed > 0.16 && kinematics.alignment() > 0.4 && (2..=4).any(has_landing) {
            self.pos = next;
            return self.jump();
        }
        let step = speed.max(0.35);
        let look = kinematics.look();
        let way = best_way(heading, look, [25.0, 50.0, 85.0], [0.7, 0.5], |way| {
            self.size.is_open(region, pos + way * step, 1.5, 0.6)
                && self
                    .size
                    .floor_below(region, pos + way * 0.9, 1.5, 0.6)
                    .is_some()
        });
        match way {
            Some(way) => {
                self.turn_to(way, 0.85);
                self.pos += self.motion.with_y(0.0);
            }
            None => self.brake(0.15),
        }
    }
}
