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

use super::polish::Rect;
use crate::math::{Aabb, DVec3};
use crate::pathfinder::route::Near;
use crate::simulation::{Motion, Player};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Finish {
    Inside(Aabb),
    Near(Near),
}

impl Finish {
    pub fn is_reached(&self, motion: &Motion, player: &Player) -> bool {
        match self {
            Self::Inside(area) => player.bounds(motion).intersects(area),
            Self::Near(near) => {
                player.pos.distance_squared(near.center) <= near.radius * near.radius
            }
        }
    }

    pub(crate) fn center(&self) -> DVec3 {
        match self {
            Self::Inside(area) => area.center(),
            Self::Near(near) => near.center,
        }
    }

    pub(crate) fn bounds(&self) -> Aabb {
        match self {
            Self::Inside(area) => *area,
            Self::Near(near) => {
                let reach = DVec3::splat(near.radius);
                Aabb::new(near.center - reach, near.center + reach)
            }
        }
    }

    pub(crate) fn nearest(&self, pos: DVec3) -> DVec3 {
        let bounds = self.bounds();
        pos.clamp(bounds.min, bounds.max)
    }

    pub(crate) fn away(&self, motion: &Motion, player: &Player) -> f64 {
        match self {
            Self::Inside(area) => {
                let bounds = player.bounds(motion);
                let gap = (area.min - bounds.max).max(bounds.min - area.max);
                gap.max(DVec3::ZERO).length()
            }
            Self::Near(near) => player.pos.distance(near.center),
        }
    }

    pub(crate) fn entry(&self, motion: &Motion, before: &Player, after: &Player) -> f64 {
        match self {
            Self::Inside(area) => {
                let (from, to) = (before.bounds(motion), after.bounds(motion));
                let mut entered: f64 = 0.0;
                for axis in 0..3 {
                    let moved = to.min[axis] - from.min[axis];
                    let gap = if from.max[axis] <= area.min[axis] {
                        area.min[axis] - from.max[axis]
                    } else if from.min[axis] >= area.max[axis] {
                        from.min[axis] - area.max[axis]
                    } else {
                        continue;
                    };
                    if moved != 0.0 {
                        entered = entered.max(gap / moved.abs());
                    }
                }
                entered.clamp(0.0, 1.0)
            }
            Self::Near(near) => {
                let from = before.pos - near.center;
                let moved = after.pos - before.pos;
                let outside = from.length_squared() - near.radius * near.radius;
                let (square, along) = (moved.length_squared(), from.dot(moved));
                if outside <= 0.0 || square == 0.0 {
                    return 0.0;
                }
                let root = (along * along - square * outside).max(0.0).sqrt();
                ((-along - root) / square).clamp(0.0, 1.0)
            }
        }
    }

    pub(crate) fn rect(&self, y: f64, half_width: f64, height: f64) -> Option<Rect> {
        let rect = |low: DVec3, high: DVec3, reach: f64| Rect {
            min: [low.x - reach, low.z - reach],
            max: [high.x + reach, high.z + reach],
        };
        match self {
            Self::Inside(area) => (y < area.max.y - 1.0E-6 && y + height > area.min.y + 1.0E-6)
                .then(|| rect(area.min, area.max, half_width)),
            Self::Near(near) => {
                let away = y - near.center.y;
                let square = near.radius * near.radius - away * away;
                (square > 1.0E-4)
                    .then(|| rect(near.center, near.center, (square / 2.0).sqrt() - 1.0E-6))
            }
        }
    }
}
