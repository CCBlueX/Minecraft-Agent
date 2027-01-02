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

use super::Sample;
use crate::math::DVec3;
use crate::simulation::{MotionTraits, PLAIN_FRICTION, SPRINT_AIR_SPEED, grip};

const AIR_DRAG: f64 = 0.91f32 as f64;
const VERTICAL_DRAG: f64 = 0.98f32 as f64;
const GRAVITY: f64 = 0.08;
pub(super) const JUMP_POWER: f64 = 0.42f32 as f64;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Momentum {
    pub delta: DVec3,
    pub keys: DVec3,
    pub drag: f64,
    rise: f64,
    late_ticks: i64,
    last_gap: i64,
}

/// @agent claude-opus-5-6
struct Steps {
    kept: f64,
    carried: f64,
    gained: f64,
    pushed: f64,
    drag: f64,
}

impl Default for Momentum {
    fn default() -> Self {
        Self {
            delta: DVec3::ZERO,
            keys: DVec3::ZERO,
            drag: drag(true, PLAIN_FRICTION),
            rise: 0.0,
            late_ticks: 0,
            last_gap: 0,
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn drag(on_ground: bool, friction: f32) -> f64 {
    match on_ground {
        true => AIR_DRAG * f64::from(friction),
        false => AIR_DRAG,
    }
}

/// @agent claude-opus-5-6
pub(crate) fn push(on_ground: bool, friction: f32) -> f64 {
    let speed = match on_ground {
        true => grip(MotionTraits::default().sprinting_speed, friction),
        false => SPRINT_AIR_SPEED,
    };
    f64::from(speed * 0.98)
}

/// @agent claude-opus-5-6
pub(crate) fn fall(velocity: f64) -> f64 {
    (velocity - GRAVITY) * VERTICAL_DRAG
}

/// @agent claude-opus-5-6
fn is_rounded(pos: DVec3) -> bool {
    [pos.x, pos.z].iter().all(|at| (at * 32.0).fract() == 0.0)
}

/// From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
/// @agent claude-opus-5-6
fn after_jump(rise: f64, ticks: i64) -> f64 {
    let after_one = fall(JUMP_POWER);
    let after_two = fall(after_one);
    match ticks {
        1 => fall(rise),
        2 if (rise - JUMP_POWER).abs() < (rise - JUMP_POWER - after_one).abs() => after_one,
        2 => after_two,
        3 if rise < 0.58 => after_one,
        3 if rise < 0.88 => after_two,
        3 => fall(after_two),
        _ => rise / ticks as f64,
    }
}

/// From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
/// @agent claude-opus-5-6
fn after_fall(rise: f64, ticks: i64) -> f64 {
    match ticks {
        1 => fall(rise),
        2 => fall(fall(
            (rise + GRAVITY * VERTICAL_DRAG) / (1.0 + VERTICAL_DRAG),
        )),
        3 => {
            let drags = VERTICAL_DRAG + VERTICAL_DRAG * VERTICAL_DRAG;
            let first = (rise + GRAVITY * (VERTICAL_DRAG + drags)) / (1.0 + drags);
            fall(fall(fall(first)))
        }
        _ => rise / ticks as f64,
    }
}

impl Momentum {
    pub fn fading(self, share: f64) -> Self {
        Self {
            delta: self.delta * DVec3::new(share, 1.0, share),
            keys: self.keys * share,
            ..self
        }
    }

    pub fn speed(&self) -> f64 {
        self.delta.x.hypot(self.delta.z)
    }

    pub fn after(&self, from: &Sample, to: &Sample) -> Self {
        let way = to.pos - from.pos;
        let flat = way.with_y(0.0);
        let gap = (to.tick - from.tick) as i64;
        let is_late = gap > 3;
        let is_rounded = is_rounded(from.pos) && is_rounded(to.pos);
        let is_remote = is_rounded || from.is_client_side && to.is_client_side;
        let is_even = gap == self.last_gap && self.late_ticks == 0;
        let moved = match is_remote && !is_late && !is_even && self.speed() > 0.08 {
            true => self.ticks_moved(from, to),
            false => gap,
        };
        let (ticks, start) = match (is_late, is_remote) {
            (false, _) => (moved, self.delta.with_y(0.0)),
            (_, true) => (i64::from(to.update_interval), DVec3::ZERO),
            _ => (1, DVec3::ZERO),
        };
        let steps = self.steps(ticks, from, to);
        let left = flat - start * steps.carried;
        let keys = self.keys(left / steps.pushed, steps.pushed, is_rounded);
        let rest = left - keys * steps.pushed;
        let velocity = start * steps.kept + keys * steps.gained + rest / ticks as f64;
        Self {
            delta: velocity.with_y(self.fall_after(way.y, ticks, to.on_ground)),
            keys,
            drag: steps.drag,
            rise: way.y,
            late_ticks: self.late_ticks + gap - moved,
            last_gap: gap,
        }
    }

    fn steps(&self, ticks: i64, from: &Sample, to: &Sample) -> Steps {
        let mut steps = Steps {
            kept: 1.0,
            carried: 0.0,
            gained: 0.0,
            pushed: 0.0,
            drag: self.drag,
        };
        for tick in 0..ticks {
            let on_ground = from.on_ground && (tick == 0 || to.on_ground);
            steps.kept *= steps.drag;
            steps.carried += steps.kept;
            steps.gained = steps.gained * steps.drag + push(on_ground, from.friction);
            steps.pushed += steps.gained;
            steps.drag = drag(on_ground, from.friction);
        }
        steps
    }

    fn ticks_moved(&self, from: &Sample, to: &Sample) -> i64 {
        let way = to.pos - from.pos;
        let gap = (to.tick - from.tick) as i64;
        let is_in_air = !from.on_ground && !to.on_ground;
        let misfit = |ticks: i64| {
            let steps = self.steps(ticks, from, to);
            let mut velocity = self.delta.y;
            let mut risen = 0.0;
            for _ in 0..ticks {
                risen += velocity;
                velocity = fall(velocity);
            }
            let flat = self.delta * steps.carried + self.keys * steps.pushed;
            let expected = flat.with_y(if is_in_air { risen } else { way.y });
            expected.distance_squared(way) + if ticks == gap { 0.0 } else { 0.01 }
        };
        let counts = [gap, gap - 1, gap + 1].into_iter();
        let possible =
            counts.filter(|ticks| *ticks >= 1 && (self.late_ticks + gap - ticks).abs() <= 1);
        let best = possible.min_by(|one, other| misfit(*one).total_cmp(&misfit(*other)));
        best.unwrap_or(gap)
    }

    fn keys(&self, pushes: DVec3, pushed: f64, is_rounded: bool) -> DVec3 {
        if pushes.length() > 1.8 {
            return self.keys;
        }
        let certainty = pushed * pushed * 0.3;
        let trust = match is_rounded {
            true => certainty / (certainty + 1.6e-3),
            false => 1.0,
        };
        self.keys.lerp(pushes, trust)
    }

    fn fall_after(&self, rise: f64, ticks: i64, on_ground: bool) -> f64 {
        match rise {
            _ if on_ground && rise.abs() < 0.04 => 0.0,
            _ if self.rise <= 0.04 && rise > 0.22 => after_jump(rise, ticks),
            _ => after_fall(rise, ticks),
        }
    }
}
