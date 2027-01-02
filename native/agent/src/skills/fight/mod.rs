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

mod blast;
mod bout;
mod chaser;
mod footwork;
mod ground;
mod opponent;
mod rules;
mod scene;
mod score;
mod striking;
mod targets;
pub mod technique;

pub use blast::Blast;
pub use footwork::Move;
pub use ground::Ground;
pub use opponent::{Foe, Opponent};
pub use rules::{Area, Rules, Strafe};
pub use scene::{Scene, Tactics};
pub use score::{Pick, Score, Scores};
pub use technique::{Skill, Technique, Techniques};

pub(super) use ground::{VOID_DEPTH, has_floor, is_solid};

use super::shoot::{AimControl, Launcher};
use super::{Agent, Body, Entity, FightingStyle, Pace, Personality, SkillLevel, Task, Walk};
use crate::item::{ItemKind, MAIN, OFFHAND};
use crate::math::{DVec3, gaussian};
use crate::navigation::{Ending, LookPurpose, Rotation, Turning};
use crate::pathfinder::route::Near;
use crate::simulation::Input;
use crate::world::Region;
use fastrand::Rng;
use footwork::Footwork;
use smallvec::SmallVec;
use std::sync::Arc;
use striking::Striking;
use targets::Targets;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Decision {
    Target(i32),
    Focus(i32, f64, &'static str),
    Move(i8, i8, f64, &'static str),
    Use(Skill),
    Over(i32),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Step {
    Stand,
    Press(Input),
    Chase(DVec3),
}

/// From LiquidBounce: [HurtTimeSync.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/killaura/features/HurtTimeSync.kt#L56-L72)
/// @agent claude-opus-5-6
pub struct Fight {
    pub skill_level: SkillLevel,
    pub personality: Personality,
    pub rules: Rules,
    pub tactics: Tactics,
    pub techniques: Techniques,
    pub aim_control: AimControl,
    targets: Targets,
    footwork: Footwork,
    striking: Striking,
    random: Rng,
    listener: Option<Box<dyn FnMut(Decision) + Send>>,
    target: Option<i32>,
    focus: Option<i32>,
    seen_ticks: u32,
    last_move: Option<(i8, i8)>,
    hurt_time: u8,
    had_totem: bool,
    popped_at: Option<u64>,
    chased: Option<(DVec3, Walk)>,
    failed_walks: u32,
    is_awaited: bool,
}

impl Fight {
    pub fn new(skill_level: SkillLevel, seed: u64) -> Self {
        Self {
            personality: Personality::BALANCED,
            rules: Rules::default(),
            tactics: Tactics::default(),
            techniques: Techniques::vanilla(),
            aim_control: AimControl::default(),
            targets: Targets::default(),
            footwork: Footwork::default(),
            striking: Striking::new(&skill_level),
            random: Rng::with_seed(seed),
            listener: None,
            target: None,
            focus: None,
            seen_ticks: 0,
            last_move: None,
            hurt_time: 0,
            had_totem: false,
            popped_at: None,
            chased: None,
            failed_walks: 0,
            is_awaited: false,
            skill_level,
        }
    }

    pub fn attack(&mut self, entity: i32) {
        self.targets.engaged = Some(entity);
        self.targets.ended = None;
        self.failed_walks = 0;
        self.is_awaited = false;
    }

    pub fn leave(&mut self, entity: i32) {
        if self.targets.engaged == Some(entity) {
            self.targets.engaged = None;
            self.is_awaited = false;
        }
    }

    pub fn has_won(&self, entity: i32) -> Option<bool> {
        let ended = self.targets.ended.filter(|(ended, _)| *ended == entity);
        ended.map(|(_, has_won)| has_won)
    }

    pub fn hunt(&mut self, is_opponent: impl Fn(&Entity) -> bool + Send + 'static) {
        self.targets.is_opponent = Some(Box::new(is_opponent));
    }

    pub fn stop(&mut self) {
        self.targets.engaged = None;
        self.targets.is_opponent = None;
    }

    pub fn listen(&mut self, listener: impl FnMut(Decision) + Send + 'static) {
        self.listener = Some(Box::new(listener));
    }

    pub fn target(&self) -> Option<i32> {
        self.target
    }

    pub fn skill(&self) -> Option<Skill> {
        self.techniques.active().map(|active| active.skill)
    }

    pub fn is_healing(&self) -> bool {
        self.techniques.active().is_some_and(|active| active.heals)
    }

    fn decide(&mut self, decision: Decision) {
        if let Some(listener) = &mut self.listener {
            listener(decision);
        }
    }

    pub fn step(
        &mut self,
        body: &mut dyn Body,
        region: &Region,
        tick: u64,
        is_eating: bool,
    ) -> Step {
        let was_hurt = body.vitals().hurt_time > self.hurt_time;
        self.hurt_time = body.vitals().hurt_time;
        self.watch_totem(body, tick);
        let eye = body.player().eye(body.motion());
        let found = self
            .targets
            .find(body, region, &self.rules, self.target, tick);
        if found != self.target {
            let over = self.target.take();
            if let Some(over) = over {
                self.decide(Decision::Over(over));
            }
            self.target = found;
            if let Some(found) = found {
                self.seen_ticks = 0;
                self.decide(Decision::Target(found));
            }
        }
        let Some((target, others)) = self.targets.around(body, eye, found, tick) else {
            return Step::Stand;
        };
        self.seen_ticks += 1;
        self.watch(body, region);
        let reaction = (self.rules.reaction * self.skill_level.reaction).round() as u32;
        let has_reacted = self.seen_ticks > reaction;
        let mut scene = Scene {
            ground: Ground::new(region, body.player().pos),
            player: *body.player(),
            keys: body.rotation().still(),
            body,
            tick,
            eye,
            target,
            others,
            rules: &self.rules,
            tactics: &self.tactics,
            skill_level: &self.skill_level,
            style: match self.targets.is_bold(tick) {
                true => FightingStyle::None,
                false => self.personality.fighting,
            },
            patience: self.personality.patience,
            proficiency: self.skill_level.proficiency(self.rules.blast_weight),
            random: &mut self.random,
            striking: &mut self.striking,
            aim_control: &mut self.aim_control,
            popped_at: self.popped_at,
            active: self.techniques.active().map(|active| active.skill),
            look: None,
            holds_keys: false,
            holds_attack: false,
            has_released: false,
        };
        if was_hurt {
            self.footwork.react_to_hit(&mut scene);
        }
        let mut used = None;
        if is_eating {
            self.techniques.stop(&mut scene);
        } else {
            if scene.active.is_none() && !scene.body.is_using_item() && tick.is_multiple_of(10) {
                scene.hold_weapon();
            }
            used = self.techniques.run(&mut scene, has_reacted);
        }
        let focused = scene.focus(self.techniques.active().is_some());
        let (aim, heading) = scene.aim(has_reacted);
        let is_chasing =
            !scene.holds_keys && scene.look.is_none() && self.footwork.is_chasing(&scene);
        let mut moved = None;
        if !scene.holds_keys && !is_chasing {
            let (options, best) = self.footwork.tick(&mut scene, heading);
            let (forward, left) = (options[best].forward, options[best].left);
            if self.listener.is_some() && self.last_move != Some((forward, left)) {
                let reason = scene.tactics.moves.reason(&scene, &options, best);
                let score = scene.tactics.moves.of(&scene, &options[best]);
                moved = Some(Decision::Move(forward, left, score, reason));
                self.last_move = Some((forward, left));
            }
        }
        let is_dying = scene.body.vitals().health <= 4.0 && scene.target.distance <= 3.5;
        scene.holds_attack |= is_eating && !is_dying;
        let target = scene.target;
        if !scene.holds_attack && has_reacted && scene.rules.can_attack {
            scene.attack(&target);
        }
        if !scene.holds_keys && !is_chasing {
            self.footwork.block_hit(&mut scene);
        }
        let opponents = [target];
        if scene.striking.has_landed(tick, &opponents) {
            let chance = scene.rules.sprint_reset_chance * scene.skill_level.technique;
            if scene.random.f64() < chance * scene.style.sprint_reset() {
                self.footwork.reset_sprint(&mut scene);
            }
        }
        let keys = Input {
            y_rot: heading.y_rot,
            x_rot: aim.x_rot,
            sprint: scene.keys.sprint && scene.keys.forward > 0,
            ..scene.keys
        };
        if let Some(skill) = used {
            self.decide(Decision::Use(skill));
        }
        if let Some((id, score, reason)) = focused.filter(|(id, ..)| self.focus != Some(*id)) {
            self.decide(Decision::Focus(id, score, reason));
        }
        self.focus = focused.map(|(id, ..)| id);
        if let Some(moved) = moved {
            self.decide(moved);
        }
        match is_chasing {
            true => Step::Chase(target.pos),
            false => Step::Press(keys),
        }
    }

    fn watch(&mut self, body: &dyn Body, region: &Region) {
        let inventory = body.inventory();
        let throws = MAIN.clone().any(|slot| {
            let kind = body.catalog().kind(inventory.get(slot).item);
            kind == ItemKind::EnderPearl || Launcher::of(kind).is_some()
        });
        if throws {
            self.aim_control.tick(body, region);
        }
    }

    fn watch_totem(&mut self, body: &dyn Body, tick: u64) {
        let off_hand = body.inventory().get(OFFHAND).item;
        let has_totem = body.catalog().kind(off_hand) == ItemKind::Totem;
        if self.had_totem && !has_totem {
            self.popped_at = Some(tick);
        }
        self.had_totem = has_totem;
    }

    pub fn rest(&mut self, body: &mut dyn Body) {
        if let Some(target) = self.target.take() {
            self.decide(Decision::Over(target));
        }
        if self.seen_ticks == 0 {
            return;
        }
        self.seen_ticks = 0;
        self.focus = None;
        self.techniques.forget();
        self.footwork.stop();
        self.aim_control.clear();
        if body.is_using_item() {
            body.release_item();
        }
    }

    fn stand(&mut self, agent: &Agent) {
        agent.act(|body| self.rest(body));
        self.stop_chasing(agent);
    }

    fn chase(&mut self, agent: &Agent, pos: DVec3) {
        let ending = self.chased.and_then(|(_, walk)| agent.ending_of(walk));
        if matches!(ending, Some(Ending::Failed(_) | Ending::Stuck)) {
            self.failed_walks += 1;
            if self.failed_walks >= 100 {
                self.targets.give_up();
            }
            if !self.failed_walks.is_multiple_of(20) {
                return;
            }
        }
        let is_near = self
            .chased
            .is_some_and(|(goal, _)| goal.distance(pos) < 1.0);
        if !is_near || ending.is_some() {
            let goal = Near {
                center: pos,
                radius: 2.0,
            };
            let walk = agent.start_walk(Arc::new(goal), None);
            self.chased = Some((pos, walk));
        }
    }

    fn stop_chasing(&mut self, agent: &Agent) {
        if self.chased.take().is_some() {
            agent.stop_walking();
        }
    }
}

impl Task for Fight {
    fn tick(&mut self, agent: &Agent) {
        agent.read(|body| self.targets.watch_engaged(body));
        let is_eating = agent.is_busy() && agent.read(|body| body.is_using_item());
        if agent.is_busy() && !is_eating || !agent.is_alive() {
            return self.stand(agent);
        }
        let (terrain, tick) = (agent.terrain(), agent.ticks());
        let step = agent.act(|body| self.step(body, terrain.region(), tick, is_eating));
        match step {
            Step::Stand => return self.stand(agent),
            Step::Press(keys) => {
                self.stop_chasing(agent);
                self.failed_walks = 0;
                agent.press(keys);
            }
            Step::Chase(pos) => self.chase(agent, pos),
        }
        if !self.is_awaited {
            agent.pause_runs();
        }
    }
}

impl Scene<'_> {
    pub fn opponents(&self) -> impl Iterator<Item = &Opponent> {
        [&self.target].into_iter().chain(&self.others)
    }

    fn aim(&mut self, has_reacted: bool) -> (Rotation, Rotation) {
        let target = &self.target;
        let (lowest, highest) = (target.bounds.min.y + 0.5, target.bounds.max.y - 0.2);
        let point = target.pos.with_y(self.eye.y.min(highest).max(lowest));
        let at_target = || (Rotation::towards(self.eye, point), Pace::Aim);
        let rotation = self.body.rotation();
        let wanted = self.look.or_else(|| has_reacted.then(at_target));
        let turning = self.body.turning();
        let heading = match turning {
            Turning::Instant => rotation,
            Turning::Paced(_) => self.body.view(),
        };
        let Some((mut aim, pace)) = wanted else {
            return (rotation, heading);
        };
        let noise = self.skill_level.noise;
        aim.y_rot += (gaussian(self.random) * noise) as f32;
        aim.x_rot += (gaussian(self.random) * noise * 0.5) as f32;
        if turning != Turning::Instant {
            let purpose = match pace {
                Pace::Aim => LookPurpose::Aim,
                Pace::Flick => LookPurpose::Steer,
            };
            self.body.look(aim, purpose);
            return (aim, heading);
        }
        let aim = self.skill_level.turn(rotation, aim, pace);
        (aim, aim)
    }

    fn focus(&mut self, is_using_skill: bool) -> Option<(i32, f64, &'static str)> {
        if self.skill_level.technique < 0.5 || is_using_skill || self.others.is_empty() {
            return None;
        }
        let options: SmallVec<[Opponent; 8]> = self.opponents().copied().collect();
        let mut best: Option<Pick> = None;
        for (index, option) in options.iter().enumerate() {
            if index > 0 && !self.sees(option) {
                continue;
            }
            let score = self.tactics.targets.of(self, option);
            if best.is_none_or(|best| score > best.score) {
                best = Some(Pick { index, score });
            }
        }
        let Pick { index, score } = best.filter(|best| best.index > 0)?;
        let reason = self.tactics.targets.reason(self, &options, index);
        self.others[index - 1] = self.target;
        self.target = options[index];
        Some((self.target.id, score, reason))
    }
}
