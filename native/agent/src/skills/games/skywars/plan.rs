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

use crate::math::{BlockPos, DVec3, block_pos};
use crate::skills::games::WayCost;
use crate::skills::games::way::across;
use strum::IntoStaticStr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, IntoStaticStr)]
#[strum(serialize_all = "snake_case")]
pub enum Activity {
    Loot,
    Middle,
    Raid,
    Hunt,
    Gather,
    Pickup,
    Hold,
    Retreat,
    Regroup,
    Doom,
}

impl Activity {
    pub fn is_chests(self) -> bool {
        matches!(self, Self::Loot | Self::Middle | Self::Raid)
    }

    pub fn phase(self) -> &'static str {
        match self {
            Self::Loot => "Looting its island",
            Self::Middle => "Going for the middle",
            Self::Raid => "Raiding an empty island",
            Self::Hunt => "Hunting",
            Self::Gather => "Gathering blocks",
            Self::Pickup => "Picking up loot",
            Self::Hold => "Holding its ground",
            Self::Retreat => "Backing off to heal",
            Self::Regroup => "Regrouping",
            Self::Doom => "Holding the middle",
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Plan {
    pub activity: Activity,
    pub score: f64,
    pub target: Option<i32>,
    pub pos: Option<DVec3>,
    pub chests: Vec<BlockPos>,
    pub needs_pearl: bool,
    pub reason: String,
}

impl Plan {
    pub fn new(activity: Activity, score: f64, reason: impl Into<String>) -> Self {
        Self {
            activity,
            score,
            target: None,
            pos: None,
            chests: Vec::new(),
            needs_pearl: false,
            reason: reason.into(),
        }
    }

    pub fn at(mut self, pos: DVec3) -> Self {
        self.pos = Some(pos);
        self
    }

    pub fn on(mut self, target: i32) -> Self {
        self.target = Some(target);
        self
    }

    pub fn opening(mut self, chests: &[BlockPos]) -> Self {
        self.chests = chests.to_vec();
        self
    }

    pub fn is_same(&self, other: &Self) -> bool {
        let is_there = match (self.pos, other.pos) {
            (Some(one), Some(other)) => block_pos(one) == block_pos(other),
            _ => true,
        };
        let is_about = self.activity == other.activity && self.target == other.target;
        is_about && (is_there || self.target.is_some())
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Foe {
    pub id: i32,
    pub pos: DVec3,
    pub health: f64,
    pub max_health: f64,
    pub gear: f64,
    pub on_ground: bool,
    pub way: WayCost,
    pub is_busy: bool,
    pub is_person: bool,
    pub allies_near: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Place {
    pub pos: DVec3,
    pub way: WayCost,
    pub chests: Vec<BlockPos>,
    pub entity: Option<i32>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(crate) struct Situation {
    pub pos: DVec3,
    pub island: DVec3,
    pub health: f64,
    pub max_health: f64,
    pub gear: f64,
    pub blocks: u32,
    pub has_weapon: bool,
    pub has_armor: bool,
    pub pearls: u32,
    pub apples: u32,
    pub seconds: u32,
    pub seconds_to_refill: Option<u32>,
    pub is_doom: bool,
    pub middle: Option<Place>,
    pub own_chests: Vec<BlockPos>,
    pub middle_chests: Vec<BlockPos>,
    pub raids: Vec<Place>,
    pub foes: Vec<Foe>,
    pub stray_allies: Vec<Place>,
    pub diggable: Option<BlockPos>,
    pub drop: Option<i32>,
    pub has_looted: bool,
    pub can_hold: bool,
}

impl Situation {
    pub fn can_go(&self, way: &WayCost) -> bool {
        way.bridge_blocks <= self.blocks
    }

    pub fn nearest_foe(&self) -> f64 {
        let foes = self.foes.iter();
        foes.map(|foe| foe.pos.distance(self.pos))
            .fold(f64::INFINITY, f64::min)
    }

    pub fn pressure(&self) -> f64 {
        (f64::from(self.seconds) / 8.0).min(35.0)
    }

    pub fn danger(&self, at: DVec3) -> f64 {
        let near = self.foes.iter().filter(|foe| across(foe.pos - at) < 18.0);
        near.map(|foe| if foe.gear > self.gear { 1.5 } else { 0.7 })
            .sum()
    }

    pub fn is_outgeared(&self) -> bool {
        let total: f64 = self.foes.iter().map(|foe| foe.gear).sum();
        self.gear < total / self.foes.len().max(1) as f64 + 2.0
    }
}
