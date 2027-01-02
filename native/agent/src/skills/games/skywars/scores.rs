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

use super::plan::{Activity, Foe, Place, Plan, Situation};
use crate::math::{DVec3, gaussian};
use crate::skills::Personality;
use crate::skills::games::way::across;
use fastrand::Rng;

/// @agent claude-opus-5-6
pub(crate) fn pick(
    mut options: Vec<Plan>,
    current: Option<&Plan>,
    whim: f64,
    random: &mut Rng,
    is_at_chest: bool,
) -> Plan {
    let is_current = |plan: &Plan| current.is_some_and(|current| plan.is_same(current));
    let keeps_chest = is_at_chest
        && current.is_some_and(|current| current.activity.is_chests())
        && options.iter().any(is_current);
    if keeps_chest {
        options.retain(|plan| !plan.activity.is_chests() || is_current(plan));
    }
    let options = options.into_iter().map(|plan| {
        let kept = if is_current(&plan) { 25.0 } else { 0.0 };
        (plan.score + gaussian(random) * 6.0 * whim + kept, plan)
    });
    let best = options.max_by(|one, other| one.0.total_cmp(&other.0));
    let best = best.map(|(_, plan)| plan).or_else(|| current.cloned());
    best.unwrap_or_else(|| Plan::new(Activity::Hold, 0.0, "nothing"))
}

/// @agent claude-opus-5-6
pub(crate) fn score(s: &Situation, p: &Personality) -> Vec<Plan> {
    let mut options = Vec::new();
    let far_middle = s.middle.as_ref().filter(|middle| {
        let distance = across(middle.pos - s.pos);
        distance > 10.0
    });
    if let Some(middle) = far_middle {
        if s.is_doom {
            let plan = Plan::new(Activity::Doom, 150.0, "border closes in");
            options.push(plan.at(middle.pos));
        }
        let is_weaker = s.foes.iter().all(|foe| foe.gear <= s.gear);
        if s.foes.len() <= 1 && !s.can_hold && is_weaker && s.can_go(&middle.way) {
            options.push(Plan::new(Activity::Doom, 20.0, "last foe").at(middle.pos));
        }
    }
    if s.nearest_foe() < 20.0 && s.health <= 6.0 + 8.0 * p.caution {
        let reason = format!("health={:.0}", s.health);
        options.push(Plan::new(Activity::Retreat, 120.0, reason));
    }
    if !s.own_chests.is_empty() {
        let rushes = s.has_looted && s.blocks >= 24 && s.has_weapon;
        let rush = if rushes {
            100.0 * (p.aggression - 0.6).max(0.0)
        } else {
            0.0
        };
        let plan = Plan::new(Activity::Loot, 100.0 - rush, "own chests");
        options.push(plan.opening(&s.own_chests));
    }
    options.extend(middle(s, p));
    if s.health >= 10.0 || s.apples > 0 {
        let raids = s.raids.iter().filter(|raid| s.can_go(&raid.way));
        let appeal = |raid: &Place| 30.0 + 30.0 * p.greed - 0.4 * raid.way.walked();
        let raids = raids.map(|raid| {
            let plan = Plan::new(Activity::Raid, appeal(raid), "empty");
            plan.at(raid.pos).opening(&raid.chests)
        });
        options.extend(raids.max_by(|one, other| one.score.total_cmp(&other.score)));
    }
    options.extend(s.foes.iter().filter_map(|foe| hunt(s, p, foe)));
    options.extend(gather(s, p));
    if let Some(drop) = s.drop.filter(|_| s.nearest_foe() > 8.0) {
        options.push(Plan::new(Activity::Pickup, 75.0, "item").on(drop));
    }
    let strays = s.stray_allies.iter().filter(|ally| s.can_go(&ally.way));
    options.extend(strays.filter_map(|ally| {
        let score = 30.0 + 40.0 * (1.0 - p.aggression / 2.0);
        let plan = Plan::new(Activity::Regroup, score, "ally").on(ally.entity?);
        Some(plan.at(ally.pos))
    }));
    if s.can_hold && s.foes.len() >= 2 {
        let geared = if s.is_outgeared() { 0.0 } else { 8.0 };
        let score = 10.0 + 35.0 * p.caution + geared - s.pressure() * 1.2;
        options.push(Plan::new(Activity::Hold, score, "foes"));
    }
    options
}

/// @agent claude-opus-5-6
fn is_ready(s: &Situation) -> bool {
    let has_looted = s.own_chests.is_empty() || s.has_looted && s.blocks >= 24;
    has_looted && s.has_weapon && s.has_armor
}

/// @agent claude-opus-5-6
fn early_caution(s: &Situation, p: &Personality) -> f64 {
    let early = ((90.0 - f64::from(s.seconds)) / 90.0).clamp(0.0, 1.0);
    let unlooted = if s.own_chests.is_empty() { 0.0 } else { 15.0 };
    (early * 30.0 + unlooted) * p.caution
}

/// @agent claude-opus-5-6
fn middle(s: &Situation, p: &Personality) -> Option<Plan> {
    let middle = s
        .middle
        .as_ref()
        .filter(|middle| s.can_go(&middle.way) && !s.is_doom)?;
    let danger = s.danger(middle.pos);
    if s.middle_chests.is_empty() {
        let seconds = s.seconds_to_refill.filter(|seconds| *seconds < 15)?;
        let score = 30.0 + 30.0 * p.greed - danger * 10.0;
        let plan = Plan::new(Activity::Middle, score, format!("refill in {seconds}s"));
        return Some(plan.at(middle.pos));
    }
    let has_looted = s.has_looted && s.own_chests.is_empty();
    if !(is_ready(s) || has_looted) || s.blocks < 8 {
        return None;
    }
    let needs = ((20.0 - s.gear) * 1.5).clamp(-15.0, 15.0);
    let unarmed = if s.has_armor && s.has_weapon {
        0.0
    } else {
        danger * 25.0
    };
    let score = 45.0 + 50.0 * p.greed + needs - danger * (10.0 + 15.0 * p.caution);
    let score = score - unarmed - early_caution(s, p);
    let plan = Plan::new(Activity::Middle, score, "chests");
    Some(plan.at(middle.pos).opening(&s.middle_chests))
}

/// @agent claude-opus-5-6
pub(crate) fn hunt(s: &Situation, p: &Personality, foe: &Foe) -> Option<Plan> {
    let is_reachable = foe.way.bridge_blocks == 0;
    let can_cross = s.blocks >= 8 || s.pearls > 0 || is_reachable && s.own_chests.is_empty();
    let is_stronger = foe.gear > s.gear && !foe.is_busy;
    let is_healthier = s.health < 14.0 && foe.health >= s.health;
    if !is_ready(s) || !can_cross || is_stronger || is_healthier {
        return None;
    }
    let needs_pearl = !is_reachable && !s.can_go(&foe.way);
    let spared = u32::from(p.aggression <= 0.6);
    if needs_pearl && !(s.pearls > spared && foe.way.distance <= 36.0 && foe.on_ground) {
        return None;
    }
    let edge = (2.0 * (s.gear - foe.gear) * (0.5 + p.caution)).clamp(-25.0, 20.0);
    let own = s.health / s.max_health.max(1.0);
    let theirs = foe.health / foe.max_health.max(1.0);
    let few = if s.foes.len() <= 2 { 12.0 } else { 0.0 };
    let busy = if foe.is_busy {
        30.0 * p.opportunism
    } else {
        0.0
    };
    let score = 15.0 + 40.0 * p.aggression + edge + 10.0 * (1.0 - theirs) + 30.0 * (own - 0.6)
        - 0.6 * foe.way.walked()
        + s.pressure()
        - early_caution(s, p)
        + few
        + busy
        + 15.0 * f64::from(foe.allies_near)
        + if foe.is_person { 20.0 } else { 0.0 }
        - if needs_pearl { 10.0 } else { 0.0 };
    let mut reason = format!("edge={edge:.1}");
    if foe.is_busy {
        reason.push_str(" busy");
    }
    if needs_pearl {
        reason.push_str(" pearl");
    }
    let plan = Plan::new(Activity::Hunt, score, reason).on(foe.id);
    Some(Plan {
        needs_pearl,
        ..plan.at(foe.pos)
    })
}

/// @agent claude-opus-5-6
fn gather(s: &Situation, p: &Personality) -> Option<Plan> {
    let block = s.diggable?;
    if s.blocks >= 16 || across(s.pos - s.island) > super::ISLAND_RADIUS + 2.0 {
        return None;
    }
    let low = if s.blocks < 6 { 25.0 } else { 0.0 };
    let late = if s.seconds > 200 { 15.0 } else { 0.0 };
    let score = 30.0 + 30.0 * p.caution + low - late;
    let plan = Plan::new(Activity::Gather, score, format!("blocks={}", s.blocks));
    Some(plan.at(block.as_dvec3() + DVec3::splat(0.5)))
}
