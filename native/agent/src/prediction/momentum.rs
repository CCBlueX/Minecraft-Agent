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
use crate::simulation::Ascent;

const AIR_DRAG: f64 = 0.91f32 as f64;
const VERTICAL_DRAG: f64 = 0.98f32 as f64;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Momentum {
    pub delta: DVec3,
    pub keys: DVec3,
    pub was_on_ground: bool,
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
    on_ground: bool,
}

impl Default for Momentum {
    fn default() -> Self {
        Self {
            delta: DVec3::ZERO,
            keys: DVec3::ZERO,
            was_on_ground: true,
            rise: 0.0,
            late_ticks: 0,
            last_gap: 0,
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn drag(on_ground: bool) -> f64 {
    if on_ground { AIR_DRAG * 0.6 } else { AIR_DRAG }
}

/// @agent claude-opus-5-6
pub(crate) fn push(on_ground: bool) -> f64 {
    if on_ground { 0.1274 } else { 0.0255 }
}

/// @agent claude-opus-5-6
fn is_rounded(pos: DVec3) -> bool {
    [pos.x, pos.z].iter().all(|at| (at * 32.0).fract() == 0.0)
}

/// From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
/// @agent claude-opus-5-6
fn after_jump(ascent: &Ascent, rise: f64, ticks: i64) -> f64 {
    let (power, share) = (ascent.jump_power, ascent.jump_share());
    let after_one = ascent.after(power);
    let after_two = ascent.after(after_one);
    match ticks {
        1 => ascent.after(rise),
        2 if (rise - power).abs() < (rise - power - after_one).abs() => after_one,
        2 => after_two,
        3 if rise < 0.58 * share => after_one,
        3 if rise < 0.88 * share => after_two,
        3 => ascent.after(after_two),
        _ => rise / ticks as f64,
    }
}

/// From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
/// @agent claude-opus-5-6
fn after_fall(ascent: &Ascent, rise: f64, ticks: i64) -> f64 {
    let (gravity, drag) = match ascent.levitation {
        Some(amplifier) => (-0.0125 * f64::from(amplifier + 1), 0.8 * VERTICAL_DRAG),
        None => (ascent.gravity.at(rise), VERTICAL_DRAG),
    };
    let after = |speed: f64| ascent.after(speed);
    match ticks {
        1 => after(rise),
        2 => after(after((rise + gravity * drag) / (1.0 + drag))),
        3 => {
            let drags = drag + drag * drag;
            let first = (rise + gravity * (drag + drags)) / (1.0 + drags);
            after(after(after(first)))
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
        let is_even = gap == self.last_gap && self.late_ticks == 0;
        let moved = match is_rounded && !is_late && !is_even && self.speed() > 0.08 {
            true => self.ticks_moved(from, to),
            false => gap,
        };
        let (ticks, start) = match (is_late, is_rounded) {
            (false, _) => (moved, self.delta.with_y(0.0)),
            (_, true) => (2, DVec3::ZERO),
            _ => (1, DVec3::ZERO),
        };
        let steps = self.steps(ticks, from, to);
        let left = flat - start * steps.carried;
        let keys = self.keys(left / steps.pushed, steps.pushed, is_rounded);
        let rest = left - keys * steps.pushed;
        let velocity = start * steps.kept + keys * steps.gained + rest / ticks as f64;
        Self {
            delta: velocity.with_y(self.fall_after(way.y, moved, to)),
            keys,
            was_on_ground: steps.on_ground,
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
            on_ground: self.was_on_ground,
        };
        for tick in 0..ticks {
            let drag = drag(steps.on_ground);
            steps.on_ground = from.on_ground && (tick == 0 || to.on_ground);
            steps.kept *= drag;
            steps.carried += steps.kept;
            steps.gained = steps.gained * drag + push(steps.on_ground);
            steps.pushed += steps.gained;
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
                velocity = to.ascent.after(velocity);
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

    fn fall_after(&self, rise: f64, ticks: i64, to: &Sample) -> f64 {
        let ascent = &to.ascent;
        match rise {
            _ if to.on_ground && rise.abs() < 0.04 => 0.0,
            _ if self.rise <= 0.04 && rise > 0.22 * ascent.jump_share() => {
                after_jump(ascent, rise, ticks)
            }
            _ => after_fall(ascent, rise, ticks),
        }
    }
}
