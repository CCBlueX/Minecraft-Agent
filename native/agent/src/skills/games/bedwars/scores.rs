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

use super::Strategy;
use crate::math::gaussian;
use crate::skills::{Personality, SkillLevel};
use fastrand::Rng;
use strum::{EnumCount, IntoStaticStr};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, EnumCount, IntoStaticStr)]
#[strum(serialize_all = "lowercase")]
pub enum Activity {
    Cover,
    Defend,
    Gear,
    Gather,
    Diamonds,
    Emeralds,
    Upgrade,
    Rush,
    Hunt,
    Help,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Traits {
    pub aggression: f64,
    pub greed: f64,
    pub caution: f64,
    pub patience: f64,
    pub skill: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(crate) struct Facts {
    pub seconds: u32,
    pub has_bed: bool,
    pub away: f64,
    pub current: Option<Activity>,
    pub has_set_out: bool,
    pub cover_layer: Option<usize>,
    pub has_cover_blocks: bool,
    pub affords_cover: bool,
    pub coverers: usize,
    pub open_spots: usize,
    pub intruder_distance: Option<f64>,
    pub defenders: usize,
    pub intruders: usize,
    pub is_nobody_home: bool,
    pub is_almost_there: bool,
    pub wish_urgency: Option<f64>,
    pub wishes_wool: bool,
    pub affords_wish: bool,
    pub can_get_diamonds: bool,
    pub diamond_mates: usize,
    pub has_enough_diamonds: bool,
    pub can_get_emeralds: bool,
    pub emerald_mates: usize,
    pub has_enough_emeralds: bool,
    pub has_sword: bool,
    pub has_iron_sword: bool,
    pub has_armor: bool,
    pub upgrade: Option<bool>,
    pub has_target: bool,
    pub is_target_avoided: bool,
    pub is_target_weak: bool,
    pub is_last_target: bool,
    pub rushers: usize,
    pub wool: u32,
    pub has_prey: bool,
    pub hunters: usize,
    pub brawl_distance: Option<f64>,
    pub helps_person: bool,
}

impl Traits {
    pub fn of(personality: &Personality, skill_level: &SkillLevel, strategy: Strategy) -> Self {
        let bounded = |value: f64| value.clamp(0.05, 0.95);
        let (aggression, caution) = match strategy {
            Strategy::Adaptive => (personality.aggression, personality.caution),
            Strategy::Rush => (1.0, 0.0),
            Strategy::HoldBase => (0.0, 1.0),
        };
        Self {
            aggression: bounded(aggression),
            greed: bounded(personality.greed),
            caution: bounded(caution),
            patience: bounded(personality.patience),
            skill: bounded((3.0 - skill_level.reaction) / 2.4),
        }
    }
}

/// @agent claude-opus-5-6
fn given(holds: bool, score: f64) -> f64 {
    if holds { score } else { 0.0 }
}

impl Facts {
    fn is_armed(&self) -> bool {
        self.has_sword && self.has_armor
    }

    fn cover(&self, t: &Traits) -> Option<f64> {
        let layer = self.cover_layer?;
        let is_early = self.seconds < 120;
        let share = (self.open_spots / 6).max(1);
        let has_none = !is_early && !self.has_cover_blocks && !self.affords_cover;
        let is_far_off = self
            .intruder_distance
            .is_some_and(|distance| distance > 12.0);
        let score = if layer == 1 { 0.5 } else { 0.2 }
            + 0.55 * t.caution
            + given(self.seconds < 90, 0.3)
            + given(layer == 1 && self.seconds < 60, 0.5)
            + given(layer > 1 && is_early, 0.6)
            - given(layer > 1 && has_none, 0.3)
            - given(self.coverers >= share, 0.45)
            + given(is_far_off, 0.3);
        Some(score - 0.6 * self.away)
    }

    fn defend(&self, t: &Traits) -> Option<f64> {
        let distance = self.intruder_distance?;
        let is_rushing = self.current == Some(Activity::Rush);
        let is_off = is_rushing && self.has_set_out && self.away > 0.25 && !self.is_nobody_home;
        let spare = self.defenders as f64 - self.intruders as f64;
        let score =
            if self.has_bed { 1.15 } else { 0.6 } + given(distance < 12.0, 0.25) + 0.2 * t.caution
                - self.away * (1.4 - 0.6 * t.caution)
                - given(is_off, 0.3)
                - given(spare >= 0.0, 0.4 + 0.2 * spare)
                - given(is_rushing && self.is_almost_there, 0.2 + 0.5 * t.aggression);
        Some(score)
    }

    fn gear(&self, t: &Traits) -> Option<f64> {
        let later = (f64::from(self.seconds) / 600.0).min(0.3);
        let needs_gear = !self.has_bed && !self.wishes_wool && !self.is_armed();
        let score = self.wish_urgency?
            + given(!self.wishes_wool, later)
            + 0.1 * t.caution
            + if self.affords_wish { 0.35 } else { -0.15 }
            + given(needs_gear, 0.35);
        Some(score - 0.5 * self.away)
    }

    fn diamonds(&self, t: &Traits) -> Option<f64> {
        let score = 0.2 + 0.6 * t.greed
            - given(self.seconds < 25, 0.35)
            - given(self.diamond_mates > 0, 0.35)
            - given(self.has_enough_diamonds, 0.6)
            - given(!self.has_sword && self.seconds > 60, 0.15);
        self.can_get_diamonds.then_some(score)
    }

    fn emeralds(&self, t: &Traits) -> Option<f64> {
        let score = 0.1 + 0.5 * t.greed + given(self.seconds > 360, 0.15)
            - given(self.emerald_mates > 0, 0.35)
            - given(self.has_enough_emeralds, 0.5)
            - given(!self.has_iron_sword && !self.has_armor, 0.2);
        (self.seconds > 150 && self.can_get_emeralds).then_some(score)
    }

    fn rush(&self, t: &Traits) -> Option<f64> {
        let is_weak = self.is_target_weak
            && !self.is_target_avoided
            && (self.cover_layer.is_none() || self.seconds > 120);
        let is_rushing = self.current == Some(Activity::Rush) && self.has_set_out;
        let score = 0.25
            + 0.7 * t.aggression
            + given(self.seconds < 60, 0.25 * t.aggression - 0.05)
            + given(self.seconds > 300, 0.2)
            + given(self.seconds > 600, 0.3)
            - given(self.has_bed && self.is_nobody_home, 0.35 * t.caution)
            - given(!self.has_sword && self.seconds > 90, 0.15)
            - given(
                self.is_target_avoided,
                if self.is_last_target { 0.2 } else { 0.5 },
            )
            + given(self.is_last_target && self.rushers > 0, 0.35)
            + given(is_rushing, 0.15)
            + given(is_weak, if self.wool >= 32 { 0.5 } else { 0.3 })
            + given(!self.has_bed && self.is_armed(), 0.35);
        self.has_target.then_some(score)
    }

    fn hunt(&self, t: &Traits) -> Option<f64> {
        let score = 0.35
            + 0.5 * t.aggression
            + given(!self.has_target, 0.45)
            + given(!self.has_bed && self.is_armed(), 0.3)
            - given(self.has_target && self.hunters > 0, 0.2);
        self.has_prey.then_some(score)
    }

    fn help(&self, t: &Traits) -> Option<f64> {
        let score =
            0.6 + 0.3 * (1.0 - t.caution) + 0.2 * t.aggression + given(self.helps_person, 0.25);
        Some(score - self.brawl_distance? / 50.0)
    }

    fn upgrade(&self, t: &Traits) -> Option<f64> {
        let score = if self.upgrade? { 0.95 } else { 0.5 } + 0.2 * t.greed;
        Some(score - 0.4 * self.away)
    }
}

/// @agent claude-opus-5-6
pub(crate) fn scores(f: &Facts, t: &Traits, strategy: Strategy) -> Vec<(Activity, f64)> {
    let gather = 0.15 + 0.2 * t.greed - 0.4 * f.away - given(!f.has_bed, 0.3);
    let near = [
        (Activity::Cover, f.cover(t)),
        (Activity::Defend, f.defend(t)),
        (Activity::Gear, f.gear(t)),
        (Activity::Gather, Some(gather)),
        (Activity::Upgrade, f.upgrade(t)),
        (Activity::Help, f.help(t)),
    ];
    let away = [
        (Activity::Diamonds, f.diamonds(t)),
        (Activity::Emeralds, f.emeralds(t)),
        (Activity::Rush, f.rush(t)),
        (Activity::Hunt, f.hunt(t)),
    ];
    let away = away.into_iter().filter(|_| strategy != Strategy::HoldBase);
    let all = near.into_iter().chain(away);
    all.filter_map(|(activity, score)| Some((activity, score?)))
        .collect()
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Habit {
    pub tastes: [f64; Activity::COUNT],
    pub current: Option<Activity>,
    pub finished: Option<Activity>,
    pub is_committed: bool,
}

impl Habit {
    pub fn choose(
        &self,
        scores: &[(Activity, f64)],
        t: &Traits,
        random: &mut Rng,
    ) -> (Activity, f64) {
        let current = scores
            .iter()
            .find(|(activity, _)| self.is_committed && Some(*activity) == self.current);
        if let Some(current) = current {
            return *current;
        }
        let noise = 0.05 + 0.15 * (1.0 - t.skill);
        let scores = scores.iter().map(|(activity, score)| {
            let kept = given(Some(*activity) == self.current, 0.15 + 0.3 * t.patience);
            let taste = self.tastes[*activity as usize];
            (*activity, score + taste + gaussian(random) * noise + kept)
        });
        let scores = scores.filter(|(activity, _)| Some(*activity) != self.finished);
        let best = scores.max_by(|one, other| one.1.total_cmp(&other.1));
        best.unwrap_or((Activity::Gather, 0.0))
    }
}
