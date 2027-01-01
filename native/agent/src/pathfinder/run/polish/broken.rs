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

use super::drive::Flat;
use super::fit::{Bound, Choice, Fitter, Hints, MARGIN, Obstacle};
use super::half::Half;
use super::plan::{Plan, Touch};
use super::rect::Rect;

const EXACT: f64 = 3.0E-6;
const UNREACHABLE: f64 = 1000.0;
const BROKEN: f64 = 1.0E-6;
const NARROW: f64 = 0.5;
const STRANGE: f64 = 0.05;

impl Fitter<'_> {
    pub fn supports(&mut self, plan: &Plan, hints: &Hints, bounds: &mut Vec<Bound>) {
        for (at, beat) in plan.beats.iter().enumerate().skip(1) {
            let Touch::Floor(top) = beat.touch else {
                continue;
            };
            let origin = Obstacle {
                at,
                is_support: true,
                rect: [1; 4],
            };
            let guide = plan.path[at];
            let rects = self.rects.tops(guide, top);
            support(&rects, guide, hints, origin, &mut |half, origin| {
                if (0.0..NARROW).contains(&half.slack(guide)) {
                    let bound = half.bound - MARGIN;
                    bounds.push(Bound {
                        half: Half { bound, ..half },
                        origin,
                    });
                }
            });
        }
    }

    pub fn broken_on(&mut self, plan: &Plan, path: &[Flat]) -> Vec<Bound> {
        let exact = Hints {
            slack: MARGIN - EXACT,
            ..Hints::default()
        };
        let mut found = Vec::new();
        self.broken(plan, &exact, path, true, &mut found);
        found
    }

    pub fn broken(
        &mut self,
        plan: &Plan,
        hints: &Hints,
        path: &[Flat],
        is_strict: bool,
        found: &mut Vec<Bound>,
    ) {
        let last = plan.beats.len();
        let mut add = |half: Half, origin: Obstacle| {
            if half.at == 0 {
                return;
            }
            let half = Half {
                bound: half.bound - MARGIN,
                ..half
            };
            let depth_of = |half: Half| -half.slack(path[half.at]);
            let depth = depth_of(half);
            if depth < BROKEN + hints.slack {
                return;
            }
            let same = found.iter_mut().rev().take(12).find(|bound| {
                bound.half.axis == half.axis
                    && bound.half.sign == half.sign
                    && (bound.half.bound - half.bound).abs() < 1.0E-3
                    && half.at - bound.half.at <= 1
            });
            match same {
                Some(bound) if depth_of(bound.half) >= depth => {}
                Some(bound) => *bound = Bound { half, origin },
                None => found.push(Bound { half, origin }),
            }
        };
        let end = Obstacle {
            at: last,
            is_support: true,
            rect: [0; 4],
        };
        let Some((finish, (_, face))) = self.finish(plan).zip(self.goal(plan)) else {
            return;
        };
        for side in (0..4).filter(|&side| side != face || hints.slack > 0.0) {
            add(finish.inside(side, last), end);
        }
        for at in 1..=last {
            let (pos, guide) = (path[at], plan.path[at]);
            let y = plan.y(at);
            let (mut low, mut high) = (y, y);
            if let Some(beat) = plan.beats.get(at) {
                match beat.touch {
                    Touch::Lift(floor) => low = low.min(floor),
                    Touch::Cancel(raised) => high = high.max(raised),
                    _ => (low, high) = (low.min(beat.y), high.max(beat.y)),
                }
                let supports = match beat.touch {
                    Touch::Floor(top) | Touch::Lift(top) => self.rects.tops(guide, top),
                    Touch::Ceiling(bottom) => self.rects.bottoms(guide, bottom),
                    Touch::Nothing | Touch::Cancel(_) => [].into(),
                };
                let is_needed = match beat.touch {
                    Touch::Nothing | Touch::Cancel(_) => false,
                    Touch::Lift(_) => supports.iter().any(|rect| rect.depth(guide) >= 0.0),
                    Touch::Floor(_) | Touch::Ceiling(_) => true,
                };
                if is_needed {
                    let origin = Obstacle {
                        at,
                        is_support: true,
                        rect: [1; 4],
                    };
                    support(&supports, guide, hints, origin, &mut add);
                }
            }
            let last_beat = &plan.beats[at - 1];
            if let Touch::Cancel(raised) = last_beat.touch {
                let origin = Obstacle {
                    at,
                    is_support: true,
                    rect: [3; 4],
                };
                let edges = self
                    .rects
                    .solid(guide, y + self.height, raised + self.height);
                let from = plan.path[at - 1];
                let [dx, dz] = [guide[0] - from[0], guide[1] - from[1]];
                let first = usize::from(dx.abs() < dz.abs());
                let mut corner = from;
                corner[first] = guide[first];
                let is_corner = deepest(&edges, guide).is_none_or(|rect| rect.depth(guide) < 0.0)
                    && deepest(&edges, corner).is_some_and(|rect| rect.depth(corner) >= 0.0);
                let place = if is_corner { corner } else { guide };
                support(&edges, place, hints, origin, &mut |half: Half, origin| {
                    let bound = half.bound.max(half.sign * place[half.axis] + MARGIN);
                    let at = if is_corner && half.axis != first {
                        at - 1
                    } else {
                        at
                    };
                    add(Half { at, bound, ..half }, origin);
                });
            }
            let is_raised = match last_beat.touch {
                Touch::Lift(_) => true,
                Touch::Cancel(_) => y > plan.y(at - 1) + BROKEN,
                _ => false,
            };
            if is_raised {
                let origin = Obstacle {
                    at,
                    is_support: true,
                    rect: [2; 4],
                };
                support(&self.rects.tops(guide, y), guide, hints, origin, &mut add);
            }
            let solid = self.rects.solid(pos, low, high + self.height);
            for rect in solid.iter().filter(|rect| rect.depth(pos) > 0.0) {
                let origin = avoided(at, rect);
                let side = match hints.sides.get(&origin) {
                    Some(&Choice::Side(side)) => side,
                    _ => rect.widest_side(plan.path[at]),
                };
                add(rect.outside(side, at), origin);
            }
            let (is_wet, is_climbing) = plan
                .beats
                .get(at)
                .map_or((false, false), |beat| (beat.is_wet, beat.is_climbing));
            let hazards = self.rects.hazards(pos, low, high + self.height);
            let climbs = self.rects.climbs(pos, y);
            for rect in hazards
                .iter()
                .filter(|_| !is_wet)
                .chain(climbs.iter().filter(|_| !is_climbing))
                .filter(|rect| rect.depth(pos) > 0.0)
            {
                add(
                    rect.outside(rect.widest_side(plan.path[at]), at),
                    avoided(at, rect),
                );
            }
            let before = path[at - 1];
            let (dx, dz) = (pos[0] - before[0], pos[1] - before[1]);
            let first = usize::from(dx.abs() < dz.abs());
            let mut corner = before;
            corner[first] = pos[first];
            let solid = self.rects.solid(pos, y, y + self.height);
            for rect in solid.iter().filter(|rect| {
                rect.depth(corner) > 1.0E-5 && rect.depth(pos) <= 0.0 && rect.depth(before) <= 0.0
            }) {
                let (from, to) = (plan.path[at - 1], plan.path[at]);
                let long = usize::from((to[0] - from[0]).abs() < (to[1] - from[1]).abs());
                let mut known_corner = from;
                known_corner[long] = to[long];
                let is_passed = long != first
                    && [from, to, known_corner]
                        .into_iter()
                        .all(|pos| rect.depth(pos) <= MARGIN);
                if is_passed && let Some(halves) = Half::keeping_order(at, from, to) {
                    for half in halves {
                        add(half, avoided(half.at, rect));
                    }
                    continue;
                }
                let side_of = |axis: usize, towards: f64| axis * 2 + usize::from(towards < 0.0);
                let ahead = side_of(first, pos[first] - before[first]);
                let other = 1 - first;
                let beside = side_of(other, pos[other] - before[other]);
                let options = [rect.outside(ahead, at), rect.outside(beside ^ 1, at - 1)];
                let depth = |half: &Half| {
                    let known = -half.slack(plan.path[half.at]);
                    known.max(0.0) * 100.0 - half.slack(path[half.at])
                };
                let best = options
                    .into_iter()
                    .filter(|half| half.at > 0)
                    .min_by(|a, b| depth(a).total_cmp(&depth(b)));
                let sides =
                    [at - 1, at].map(|at| rect.outside(rect.widest_side(plan.path[at]), at));
                let is_strange = best.is_none_or(|half| half.slack(plan.path[half.at]) < -STRANGE);
                let known = sides
                    .into_iter()
                    .find(|half| half.at > 0 && half.slack(path[half.at]) < 0.0)
                    .filter(|_| is_strange);
                if let Some(half) = known.or(best.filter(|_| !is_strange || is_strict)) {
                    add(half, avoided(half.at, rect));
                }
            }
        }
    }
}

/// @agent claude-opus-5-6
fn avoided(at: usize, rect: &Rect) -> Obstacle {
    Obstacle {
        at,
        is_support: false,
        rect: [rect.min[0], rect.min[1], rect.max[0], rect.max[1]].map(f64::to_bits),
    }
}

/// @agent claude-opus-5-6
fn support(
    rects: &[Rect],
    guide: Flat,
    hints: &Hints,
    origin: Obstacle,
    add: &mut impl FnMut(Half, Obstacle),
) {
    let chosen = match hints.sides.get(&origin) {
        Some(&Choice::Landing(rect)) => Some(rect),
        _ => deepest(rects, guide),
    };
    let Some(rect) = chosen else {
        let missing = Half {
            at: origin.at,
            axis: 0,
            sign: 1.0,
            bound: guide[0] - UNREACHABLE,
        };
        return add(missing, origin);
    };
    for side in 0..4 {
        add(rect.inside(side, origin.at), origin);
    }
}

/// @agent claude-opus-5-6
pub(super) fn deepest(rects: &[Rect], pos: Flat) -> Option<Rect> {
    rects
        .iter()
        .copied()
        .max_by(|a, b| a.depth(pos).total_cmp(&b.depth(pos)))
}
