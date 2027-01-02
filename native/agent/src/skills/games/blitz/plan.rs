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

use crate::math::BlockPos;
use crate::skills::games::WayCost;
use strum::IntoStaticStr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, IntoStaticStr)]
#[strum(serialize_all = "lowercase")]
pub enum Choice {
    Loot(BlockPos),
    Hunt(i32),
    Hold,
    Seek,
    Explore,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Plan {
    pub choice: Choice,
    pub score: f64,
    pub reason: String,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Rival {
    pub id: i32,
    pub gear: f64,
    pub health: f64,
    pub way: WayCost,
    pub is_busy: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(crate) struct Scene {
    pub equipment: f64,
    pub gear: f64,
    pub is_armed: bool,
    pub can_explore: bool,
    pub seconds_to_refill: Option<u32>,
    pub rivals: Vec<Rival>,
    pub chests: Vec<(BlockPos, WayCost)>,
}

impl Plan {
    fn new(choice: Choice, score: f64, reason: impl Into<String>) -> Self {
        Self {
            choice,
            score,
            reason: reason.into(),
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn gear_score(equipment: f64, health: f64) -> f64 {
    equipment * (0.5 + 0.5 * health.clamp(0.0, 1.0))
}

/// @agent claude-opus-5-6
fn cost(way: &WayCost) -> f64 {
    way.walked() * 0.25
}

/// @agent claude-opus-5-6
fn keep(options: Vec<Plan>, current: Option<Choice>) -> Option<Plan> {
    let is_loot = |plan: &Plan| matches!(plan.choice, Choice::Loot(_));
    let best = options
        .iter()
        .max_by(|one, other| one.score.total_cmp(&other.score))?;
    let kept = options.iter().find(|plan| Some(plan.choice) == current);
    let kept = kept.filter(|kept| {
        let is_committed = is_loot(kept) && is_loot(best);
        is_committed || best.score - kept.score <= 6.0
    });
    Some(kept.unwrap_or(best).clone())
}

impl Scene {
    fn weakness(&self) -> f64 {
        (1.0 - self.equipment / 24.0).clamp(0.0, 1.0)
    }

    fn loot(&self, (chest, way): &(BlockPos, WayCost), reason: &str) -> Plan {
        let score = 8.0 + 32.0 * self.weakness() - cost(way);
        Plan::new(Choice::Loot(*chest), score, reason)
    }

    fn hunt(&self, rival: &Rival) -> Plan {
        let advantage = self.gear - rival.gear;
        let busy = if rival.is_busy { 8.0 } else { 0.0 };
        let score = 20.0 + advantage + 12.0 * (1.0 - rival.health) + busy - cost(&rival.way);
        let reason = format!("advantage={advantage:.1}");
        Plan::new(Choice::Hunt(rival.id), score, reason)
    }

    pub fn plan(&self, current: Option<Choice>) -> Plan {
        if !self.is_armed {
            let near = self.chests.iter().filter(|(_, way)| way.distance <= 32.0);
            let near = near.map(|chest| self.loot(chest, "unarmed")).collect();
            if let Some(plan) = keep(near, current) {
                return plan;
            }
        }
        if self.can_explore && self.rivals.is_empty() && self.weakness() <= 0.15 {
            return Plan::new(Choice::Seek, 0.0, "nobody in sight");
        }
        let is_better = |rival: &Rival| rival.gear - self.gear > 4.0;
        let is_outgeared = !self.rivals.is_empty() && self.rivals.iter().all(is_better);
        let reason = if is_outgeared { "outgeared" } else { "gear" };
        let loots = self.chests.iter().map(|chest| self.loot(chest, reason));
        let hunts = self.rivals.iter().map(|rival| self.hunt(rival));
        let explore = || Plan::new(Choice::Explore, 0.0, "nothing known");
        if !is_outgeared {
            return keep(loots.chain(hunts).collect(), current).unwrap_or_else(explore);
        }
        if let Some(plan) = keep(loots.collect(), current) {
            return plan;
        }
        let is_refilled_soon = self.seconds_to_refill.is_some_and(|seconds| seconds <= 60);
        if is_refilled_soon {
            return Plan::new(Choice::Hold, 0.0, "outgeared until the refill");
        }
        if self.can_explore {
            return explore();
        }
        keep(hunts.collect(), current).unwrap_or_else(explore)
    }
}

/// @agent claude-opus-5-6
pub(crate) fn is_danger(distance: f64, approach: f64, is_evading: bool) -> bool {
    match is_evading {
        true => distance <= 8.0,
        false => distance <= 3.0 || distance <= 6.0 && approach >= 0.05,
    }
}
