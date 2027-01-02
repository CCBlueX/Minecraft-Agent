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

mod blasting;
mod bow;
mod buckets;
mod fleeing;
mod healing;
mod placing;
mod shielding;
mod smash;
mod throwing;

pub use blasting::{Anchor, Crystal};
pub use bow::Bow;
pub use buckets::{Drain, LavaTap, WaterClutch, WebEscape};
pub use fleeing::BlastEscape;
pub use healing::{GoldenApple, Soup, Splash};
pub use placing::{BlockPearl, Cobweb};
pub use shielding::{Guard, ShieldBreak, Totem};
pub use smash::MaceSmash;
pub use throwing::{EscapePearl, Pearl, Rod, Throw};

use super::scene::Scene;
use crate::skills::FightingStyle;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Skill {
    Totem,
    Guard,
    ShieldBreak,
    GoldenApple,
    BlockPearl,
    WaterClutch,
    MaceSmash,
    Pearl,
    Cobweb,
    Crystal,
    Anchor,
    Bow,
    Rod,
    Throw,
    PotHeal,
    PotBuff,
    Soup,
    WebEscape,
    BlastEscape,
    Drain,
    LavaTap,
    Custom(&'static str),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Profile {
    pub skill: Skill,
    pub priority: i32,
    pub cooldown: u32,
    pub is_defensive: bool,
    pub is_interruptible: bool,
    pub heals: bool,
}

/// @agent claude-opus-5-6
pub trait Technique: Send {
    fn profile(&self) -> Profile;

    fn can_use(&mut self, scene: &mut Scene) -> bool;

    fn start(&mut self, scene: &mut Scene);

    fn tick(&mut self, scene: &mut Scene) -> bool;

    fn stop(&mut self, scene: &mut Scene) {
        scene.hold_weapon();
    }
}

/// @agent claude-opus-5-6
struct Known {
    profile: Profile,
    technique: Box<dyn Technique>,
    ready_at: u64,
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub struct Techniques {
    known: Vec<Known>,
    active: Option<usize>,
    awaited: Option<Skill>,
}

impl Profile {
    pub const fn new(skill: Skill, priority: i32, cooldown: u32) -> Self {
        Self {
            skill,
            priority,
            cooldown,
            is_defensive: false,
            is_interruptible: false,
            heals: false,
        }
    }
}

impl FightingStyle {
    fn favour(self, skill: Skill) -> f64 {
        let is_favoured = match self {
            Self::Defensive => matches!(
                skill,
                Skill::Guard | Skill::GoldenApple | Skill::PotHeal | Skill::Soup
            ),
            Self::Kiter => matches!(skill, Skill::Bow | Skill::Rod),
            Self::Trickster => matches!(skill, Skill::Pearl | Skill::Cobweb),
            _ => false,
        };
        if is_favoured { 2.0 } else { 1.0 }
    }
}

impl Techniques {
    pub fn vanilla() -> Self {
        let mut techniques = Self::default();
        techniques.push(Totem::default());
        techniques.push(WaterClutch::default());
        techniques.push(BlastEscape);
        techniques.push(WebEscape::default());
        techniques.push(EscapePearl::default());
        techniques.push(ShieldBreak::default());
        techniques.push(Splash::heal());
        techniques.push(Soup::default());
        techniques.push(GoldenApple::default());
        techniques.push(Splash::buff());
        techniques.push(BlockPearl::default());
        techniques.push(Drain::default());
        techniques.push(Anchor::default());
        techniques.push(Crystal::default());
        techniques.push(MaceSmash::default());
        techniques.push(LavaTap::default());
        techniques.push(Guard);
        techniques.push(Cobweb::default());
        techniques.push(Rod::default());
        techniques.push(Throw::default());
        techniques.push(Bow::default());
        techniques.push(Pearl::default());
        techniques
    }

    pub fn push(&mut self, technique: impl Technique + 'static) {
        let profile = technique.profile();
        let index = self
            .known
            .partition_point(|known| known.profile.priority >= profile.priority);
        self.active = self
            .active
            .map(|active| active + usize::from(active >= index));
        let known = Known {
            profile,
            technique: Box::new(technique),
            ready_at: 0,
        };
        self.known.insert(index, known);
    }

    pub fn remove(&mut self, skill: Skill) {
        let active = self.active();
        self.known.retain(|known| known.profile.skill != skill);
        let mut known = self.known.iter();
        self.active = active.and_then(|active| known.position(|known| known.profile == active));
    }

    pub fn active(&self) -> Option<Profile> {
        self.active.map(|index| self.known[index].profile)
    }

    pub(super) fn run(&mut self, scene: &mut Scene, has_reacted: bool) -> Option<Skill> {
        let can_switch = self.active().is_none_or(|active| active.is_interruptible);
        let next = can_switch.then(|| self.next(scene, has_reacted)).flatten();
        if next.is_some() && scene.body.is_using_item() {
            self.awaited = next.map(|index| self.known[index].profile.skill);
            self.stop(scene);
            scene.release();
            return None;
        }
        self.awaited = None;
        if let Some(index) = next {
            self.stop(scene);
            let known = &mut self.known[index];
            let favour = scene.style.favour(known.profile.skill);
            let cooldown = f64::from(known.profile.cooldown) * scene.proficiency.cooldown;
            known.ready_at = scene.tick + (cooldown / favour).round() as u64;
            scene.active = Some(known.profile.skill);
            known.technique.start(scene);
            self.active = Some(index);
        }
        if let Some(active) = self.active
            && !self.known[active].technique.tick(scene)
        {
            self.stop(scene);
        }
        next.map(|index| self.known[index].profile.skill)
    }

    fn next(&mut self, scene: &mut Scene, has_reacted: bool) -> Option<usize> {
        let current = self.active().map(|active| active.priority);
        for (index, known) in self.known.iter_mut().enumerate() {
            let profile = known.profile;
            if current.is_some_and(|current| profile.priority <= current) {
                return None;
            }
            let is_allowed = (has_reacted || profile.is_defensive)
                && scene.tick >= known.ready_at
                && !scene.rules.forbidden.contains(&profile.skill)
                && known.technique.can_use(scene);
            if !is_allowed {
                continue;
            }
            let chance = scene.proficiency.chance * scene.style.favour(profile.skill);
            if self.awaited == Some(profile.skill) || scene.random.f64() < chance {
                return Some(index);
            }
            known.ready_at = scene.tick + if profile.cooldown == 0 { 1 } else { 20 };
        }
        None
    }

    pub(super) fn stop(&mut self, scene: &mut Scene) {
        if let Some(active) = self.active.take() {
            self.known[active].technique.stop(scene);
        }
        scene.active = None;
    }

    pub(super) fn forget(&mut self) {
        self.active = None;
    }
}
