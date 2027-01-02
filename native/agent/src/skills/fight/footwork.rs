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

use super::chaser::play;
use super::ground::is_solid;
use super::opponent::{Foe, Opponent, flat_distance};
use super::rules::Strafe;
use super::scene::Scene;
use super::score::{Score, Scores};
use super::technique::Skill;
use crate::item::ItemKind;
use crate::math::{DVec3, IVec3, block_pos};
use crate::navigation::Rotation;
use crate::simulation::{Input, Player};
use crate::skills::{FightingStyle, Hand};
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Move {
    pub forward: i8,
    pub left: i8,
    pub player: Player,
    pub range: f64,
    pub is_ready: bool,
    pub is_weaving: bool,
    pub threat: Option<DVec3>,
    pub danger: f64,
    pub room: f64,
}

/// From LiquidBounce: [Outnumbered.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Outnumbered.kt#L60-L60)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Footwork {
    strafe: i8,
    strafe_until: u64,
    is_strafing: bool,
    release_ticks: u32,
    steps_back: bool,
    feint_at: u64,
    feint_until: u64,
    block_until: Option<u64>,
    jumps: bool,
}

impl Move {
    fn distance_to(&self, opponent: &Opponent) -> f64 {
        flat_distance(self.player.pos, opponent.pos) - opponent.bounds.size().x / 2.0
    }
}

/// @agent claude-opus-5-6
fn drop_behind(scene: &Scene, from: DVec3, at: DVec3) -> f64 {
    let way = (at - from).with_y(0.0);
    if !scene.rules.guards_edges || way.length_squared() < 1.0e-4 {
        return 0.0;
    }
    let is_carried = scene.others.is_empty() || scene.rules.has_old_combat;
    let carry = if is_carried { 6.0 } else { 3.0 };
    carry - scene.ground.distance_to_void(at, way.normalize(), carry)
}

impl Scores<Move> {
    pub fn vanilla() -> Self {
        Self(vec![
            Score::new("range", 1.0, |scene, step: &Move| {
                let over = step.distance_to(&scene.target) - step.range;
                match step.is_ready {
                    _ if over < 0.0 => over,
                    true => -over,
                    false => -over / 2.0,
                }
            }),
            Score::new("crowd", 1.0, |scene, step: &Move| {
                let others = scene.others.iter().map(|other| step.distance_to(other));
                (others.fold(f64::INFINITY, f64::min) - 3.8).min(0.0)
            }),
            Score::new("danger", 6.0, |_, step: &Move| -step.danger * step.room),
            Score::new("edge", 1.0, |scene, step: &Move| {
                let drops = scene.opponents();
                let drops = drops.map(|other| drop_behind(scene, other.pos, step.player.pos));
                -drops.sum::<f64>()
            }),
            Score::new("void", 1.0, |scene, step: &Move| {
                if !scene.rules.guards_edges {
                    return 0.0;
                }
                let (near, weight) = match scene.rules.ring_center {
                    Some(_) => (2.0, 1.0),
                    None => (8.0, 0.5),
                };
                weight * (scene.ground.nearest_void(step.player.pos, near) - near)
            }),
            Score::new("push", 0.5, |scene, step: &Move| {
                drop_behind(scene, step.player.pos, scene.target.pos)
            }),
            Score::new("ring", 0.1, |scene, step: &Move| {
                let center = scene.rules.ring_center;
                center.map_or(0.0, |center| -flat_distance(step.player.pos, center))
            }),
            Score::new("blast", 2.0, |_, step: &Move| {
                let threat = step.threat;
                threat.map_or(0.0, |threat| {
                    (flat_distance(step.player.pos, threat) - 5.0).min(0.0)
                })
            }),
            Score::new("weave", 2.0, |_, step: &Move| {
                f64::from(u8::from(step.is_weaving))
            }),
        ])
    }
}

impl Footwork {
    pub(super) fn stop(&mut self) {
        self.release_ticks = 0;
        self.block_until = None;
    }

    pub(super) fn reset_sprint(&mut self, scene: &mut Scene) {
        let is_ring = scene.rules.ring_center.is_some();
        self.release_ticks = match scene.rules.has_old_combat {
            true => scene.random.u32(2..4),
            false if is_ring => 1,
            false => scene.random.u32(1..3),
        };
        self.steps_back = !is_ring && scene.random.f64() < 0.3;
    }

    pub(super) fn react_to_hit(&mut self, scene: &mut Scene) {
        if scene.style.hits_back() {
            scene.striking.hit_back_until = scene.tick + 3;
            if scene.rules.has_old_combat {
                scene.striking.click_now(scene.tick);
            }
        }
        if !scene.rules.reacts_to_hits {
            return;
        }
        let chance = scene.skill_level.technique * 0.8;
        self.jumps = scene.player.on_ground && scene.random.f64() < chance;
        if scene.random.f64() < chance {
            scene.striking.hit_back_until = scene.tick + 3;
        }
    }

    pub(super) fn is_chasing(&self, scene: &Scene) -> bool {
        let (pos, target) = (scene.player.pos, &scene.target);
        let guards_edges = scene.rules.guards_edges;
        let mut others = scene.others.iter();
        let is_crowded = others.any(|other| flat_distance(pos, other.pos) <= 8.0);
        let is_at_rim = guards_edges && scene.ground.nearest_void(pos, 5.0) < 5.0;
        if !scene.player.on_ground || is_crowded || is_at_rim {
            return false;
        }
        let distance = flat_distance(pos, target.pos);
        if distance > 2.5 && scene.ground.has_void_between(pos, target.pos) {
            return !guards_edges;
        }
        let kept = self.kept_distance(scene).unwrap_or(0.0);
        let is_far = distance > (kept + 2.0).max(8.0) && scene.others.is_empty();
        is_far || !scene.sees(target)
    }

    pub(super) fn tick(
        &mut self,
        scene: &mut Scene,
        aim: Rotation,
    ) -> (SmallVec<[Move; 9]>, usize) {
        if scene.style == FightingStyle::Trickster {
            self.feint(scene);
        }
        let options = self.moves(scene, aim);
        if scene.tick >= self.strafe_until {
            self.switch_strafe(scene, &options);
        }
        let forwards = match self.release_ticks {
            0 => -1..=1,
            _ if !scene.player.on_ground || scene.body.vitals().hurt_time > 0 => -1..=1,
            _ => {
                self.release_ticks -= 1;
                if self.steps_back { -1..=0 } else { 0..=0 }
            }
        };
        let mut options: SmallVec<[Move; 9]> = options
            .into_iter()
            .filter(|option| forwards.contains(&option.forward))
            .collect();
        let may_weave = scene.player.on_ground || scene.body.vitals().hurt_time == 0;
        for option in &mut options {
            option.is_weaving = self.is_strafing && may_weave && option.left == self.strafe;
        }
        let best = scene.tactics.moves.best(scene, &options);
        let best = best.map_or(0, |best| best.index);
        let chosen = options[best];
        scene.keys.forward = chosen.forward;
        scene.keys.left = chosen.left;
        scene.keys.sprint = chosen.forward > 0;
        let is_blocked = chosen.forward > 0 && self.has_step_up(scene, aim);
        scene.keys.jump = scene.player.on_ground && is_blocked || std::mem::take(&mut self.jumps);
        (options, best)
    }

    fn has_step_up(&self, scene: &Scene, aim: Rotation) -> bool {
        let ahead = Rotation { x_rot: 0.0, ..aim }.view();
        let feet = block_pos(scene.player.pos + ahead * 0.8);
        let [is_step, above, over] =
            [0, 1, 2].map(|up| is_solid(scene.region(), feet + IVec3::Y * up));
        is_step && !above && !over
    }

    fn moves(&self, scene: &Scene, aim: Rotation) -> SmallVec<[Move; 9]> {
        let lefts = match scene.rules.strafe {
            Strafe::Free => -1..=1,
            Strafe::Left => 1..=1,
            Strafe::Right => -1..=-1,
        };
        let (range, threat) = (self.range(scene), self.threat(scene));
        let is_ready = range < 3.5 && !scene.is_charging();
        let room = match scene.rules.guards_edges {
            true => {
                let room = scene.ground.room(scene.player.pos, 12.0);
                ((room - 7.0) / 4.0).clamp(0.0, 1.0)
            }
            false => 1.0,
        };
        let mut moves = SmallVec::new();
        for forward in -1..=1 {
            for left in lefts.clone() {
                let input = Input {
                    forward,
                    left,
                    sprint: forward > 0,
                    ..aim.still()
                };
                let (player, danger) = play(scene, input);
                moves.push(Move {
                    forward,
                    left,
                    player,
                    range,
                    is_ready,
                    is_weaving: false,
                    threat,
                    danger,
                    room,
                });
            }
        }
        moves
    }

    fn switch_strafe(&mut self, scene: &mut Scene, options: &[Move]) {
        let side = |left: i8| {
            let mut options = options.iter();
            let option = options.find(|option| option.forward == 0 && option.left == left);
            option.map(|option| scene.tactics.moves.of(scene, option))
        };
        let sides = (side(-1), side(1));
        self.strafe = match sides {
            (Some(right), Some(left)) if (right - left).abs() > 0.1 => {
                if left > right {
                    1
                } else {
                    -1
                }
            }
            (None, Some(_)) => 1,
            (Some(_), None) => -1,
            _ if scene.random.bool() => 1,
            _ => -1,
        };
        let chance = scene.skill_level.strafe * scene.style.strafe();
        self.is_strafing = scene.random.f64() < chance;
        self.strafe_until = scene.tick + scene.random.u64(10..36);
    }

    fn range(&self, scene: &Scene) -> f64 {
        let is_charging = scene.is_charging();
        let is_ring = scene.rules.ring_center.is_some();
        let is_waiting = !scene.rules.has_old_combat
            && scene.skill_level.technique >= 0.5
            && !is_ring
            && (scene.target.hurt_time > 2 || is_charging);
        if scene.target.foe == Foe::Creeper && is_waiting && scene.target.swell == 0 {
            return 5.0;
        }
        if scene.tick < self.feint_until {
            return 3.5;
        }
        if let Some(kept) = self.kept_distance(scene) {
            return kept;
        }
        match scene.others.is_empty() {
            _ if is_waiting => scene.max_reach() + 0.1,
            true if scene.min_reach() > 0.0 => scene.min_reach() + 0.5,
            true => 0.6,
            false if is_ring => scene.reach() - 1.3,
            false => scene.reach() - 0.3,
        }
    }

    fn kept_distance(&self, scene: &Scene) -> Option<f64> {
        let waits = || scene.is_charging().then_some(3.5);
        match scene.style {
            FightingStyle::Defensive => waits(),
            FightingStyle::Kiter if scene.has(ItemKind::Bow) && scene.has(ItemKind::Arrow) => {
                Some(10.0)
            }
            FightingStyle::Kiter if scene.has(ItemKind::FishingRod) => Some(5.5),
            FightingStyle::Kiter => waits(),
            _ => None,
        }
    }

    fn threat(&self, scene: &Scene) -> Option<DVec3> {
        let pos = scene.player.pos;
        let is_threat = |at: DVec3, slack: f64| {
            let distance = at.distance(pos);
            distance < 4.5 && distance <= at.distance(scene.target.pos) + slack
        };
        let mut entities = scene.body.entities().iter().filter(|entity| {
            let name = scene.body.catalog().entity_name(entity.kind);
            name == "end_crystal" && pos.y >= entity.pos.y - 0.25
        });
        let crystal = entities.find(|entity| is_threat(entity.pos, 0.4));
        if crystal.is_some() {
            return crystal.map(|crystal| crystal.pos);
        }
        let is_harmless = scene.body.environment().respawn_anchor_works;
        if scene.active == Some(Skill::Anchor) || scene.rules.blast_weight == 0.0 || is_harmless {
            return None;
        }
        let feet = block_pos(pos);
        for x in -3..=3 {
            for z in -3..=3 {
                for y in 0..=1 {
                    let cell =
                        feet + block_pos(DVec3::new(f64::from(x), f64::from(y), f64::from(z)));
                    let center = cell.as_dvec3() + 0.5;
                    if scene.has_block(cell, "respawn_anchor") && is_threat(center, 0.6) {
                        return Some(center);
                    }
                }
            }
        }
        None
    }

    fn feint(&mut self, scene: &mut Scene) {
        if scene.tick < self.feint_at || scene.target.distance > scene.reach() + 0.5 {
            return;
        }
        self.feint_at = scene.tick + scene.random.u64(40..90);
        if scene.random.f64() < 0.4 {
            self.feint_until = scene.tick + scene.random.u64(5..11);
        }
    }

    pub(super) fn block_hit(&mut self, scene: &mut Scene) {
        let is_sword = scene.main_hand() == ItemKind::Sword;
        if scene.active.is_some() || !scene.rules.has_old_combat || !is_sword {
            self.block_until = None;
            return;
        }
        let has_just_hit = scene
            .striking
            .last_attack
            .is_some_and(|at| scene.tick == at);
        if has_just_hit && scene.random.f64() < 0.3 * scene.skill_level.technique {
            self.block_until = Some(scene.tick + scene.random.u64(2..5));
            scene.body.use_item(Hand::Main);
        } else if self.block_until.is_some_and(|until| scene.tick >= until) {
            self.block_until = None;
            scene.release();
        }
    }
}
