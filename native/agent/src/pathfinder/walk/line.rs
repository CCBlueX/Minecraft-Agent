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

use super::{Abilities, costs};
use crate::math::{BlockPos, IVec3};
use crate::pathfinder::route::Goal;
use crate::pathfinder::terrain::{Link, Rules};

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Line {
    walk: f64,
    can_jump: bool,
    max_drop: i32,
    has_discounts: bool,
    links: Vec<(Link, f64)>,
}

impl Line {
    pub fn new(rules: &Rules, abilities: &Abilities, goal: &dyn Goal) -> Self {
        let is_fast = abilities.can_parkour && abilities.risky_jumps;
        let mut line = Self {
            walk: abilities.walk() * if is_fast { 0.7 } else { 1.0 },
            can_jump: abilities.can_parkour,
            max_drop: abilities.max_drop().max(abilities.safe_fall + 4),
            has_discounts: rules.has_discounts(),
            links: Vec::new(),
        };
        let mut links: Vec<(Link, f64)> = rules
            .links()
            .iter()
            .map(|link| (*link, link.cost + line.without_links(link.to, goal)))
            .collect();
        for _ in 0..links.len() {
            let known = links.clone();
            for (link, rest) in &mut links {
                for (next, beyond) in &known {
                    let way = line.between(next.from - link.to);
                    *rest = rest.min(link.cost + way + beyond);
                }
            }
            if links == known {
                break;
            }
        }
        line.links = links;
        line
    }

    fn between(&self, travel: IVec3) -> f64 {
        costs::between(travel, self.walk, self.can_jump, self.max_drop)
    }

    fn without_links(&self, pos: BlockPos, goal: &dyn Goal) -> f64 {
        goal.estimate(pos, &|travel| self.between(travel))
    }

    pub fn estimate(&self, pos: BlockPos, goal: &dyn Goal) -> f64 {
        if self.has_discounts {
            return 0.0;
        }
        let direct = self.without_links(pos, goal);
        let linked = self
            .links
            .iter()
            .map(|(link, rest)| self.between(link.from - pos) + rest);
        linked.fold(direct, f64::min)
    }
}
