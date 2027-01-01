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

use super::broken::deepest;
use super::drive::Flat;
use super::fit::{Choice, Fit, Fitter, Hints, Obstacle};
use super::plan::{Plan, Touch};
use super::rect::Rect;

impl Fitter<'_> {
    fn others(
        &mut self,
        plan: &Plan,
        hints: &Hints,
        origin: &Obstacle,
        pos: Flat,
        reach: f64,
    ) -> Vec<Choice> {
        let at = origin.at;
        let guide = plan.path[at];
        let known = hints.sides.get(origin).copied();
        let mut others: Vec<(f64, Choice)> = if origin.is_support {
            let rects = match (origin.rect[0], plan.beats.get(at).map(|beat| beat.touch)) {
                (2, _) => self.rects.tops(guide, plan.y(at)),
                (3, _) => match plan.beats[at - 1].touch {
                    Touch::Cancel(raised) => {
                        self.rects
                            .solid(guide, plan.y(at) + self.height, raised + self.height)
                    }
                    _ => return Vec::new(),
                },
                (1, Some(Touch::Floor(top) | Touch::Lift(top))) => self.rects.tops(guide, top),
                (1, Some(Touch::Ceiling(bottom))) => self.rects.bottoms(guide, bottom),
                _ => return Vec::new(),
            };
            let used = known.or_else(|| deepest(&rects, guide).map(Choice::Landing));
            rects
                .iter()
                .map(|rect| (-rect.depth(pos), Choice::Landing(*rect)))
                .filter(|&(_, choice)| Some(choice) != used)
                .collect()
        } else {
            let [x0, z0, x1, z1] = origin.rect.map(f64::from_bits);
            let rect = Rect {
                min: [x0, z0],
                max: [x1, z1],
            };
            let used = known.unwrap_or_else(|| Choice::Side(rect.widest_side(plan.path[at])));
            (0..4)
                .map(|side| (-rect.outside(side, at).slack(pos), Choice::Side(side)))
                .filter(|&(_, choice)| choice != used)
                .collect()
        };
        others.retain(|&(depth, _)| depth < reach);
        others.sort_unstable_by(|a, b| a.0.total_cmp(&b.0));
        others.into_iter().map(|(_, choice)| choice).collect()
    }

    pub fn flip(&mut self, plan: &Plan, hints: &mut Hints, mut fit: Fit, reach: f64) -> Fit {
        let mut order: Vec<usize> = (0..fit.bounds.len())
            .filter(|&index| fit.weights[index] > 1.0E-3)
            .collect();
        order.sort_unstable_by(|&a, &b| fit.weights[b].total_cmp(&fit.weights[a]));
        let origins: Vec<_> = order
            .iter()
            .map(|&index| fit.bounds[index].origin)
            .collect();
        for origin in origins {
            let pos = fit.curve.path[origin.at];
            for side in self.others(plan, hints, &origin, pos, reach) {
                let mut tried = Hints {
                    sides: hints.sides.clone(),
                    ..Hints::default()
                };
                for (bound, &weight) in fit.bounds.iter().zip(&fit.weights) {
                    if bound.origin != origin {
                        tried.bounds.push(*bound);
                        tried.weights.push(weight);
                    }
                }
                tried.sides.insert(origin, side);
                let least = fit.merit + 1.0E-4;
                if let Some(better) = self.fit(plan, &tried, least)
                    && better.merit > least
                {
                    hints.sides = tried.sides;
                    fit = better;
                    break;
                }
            }
        }
        fit
    }
}
