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

use super::technique::Skill;
use crate::math::{Aabb, DVec3};
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Area {
    Box(Aabb),
    Sphere(DVec3, f64),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, FromRepr)]
#[repr(u8)]
pub enum Strafe {
    #[default]
    Free,
    Left,
    Right,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Rules {
    pub forbidden: Vec<Skill>,
    pub has_old_combat: bool,
    pub has_instant_soup: bool,
    pub can_crit: bool,
    pub can_attack: bool,
    pub reacts_to_hits: bool,
    pub always_guards: bool,
    pub guards_edges: bool,
    pub retaliates: bool,
    pub hunts: bool,
    pub blast_weight: f64,
    pub ring_center: Option<DVec3>,
    pub area: Option<Area>,
    pub range: f64,
    pub strafe: Strafe,
    pub cps: f64,
    pub reaction: f64,
    pub crit_chance: f64,
    pub sprint_reset_chance: f64,
}

impl Rules {
    pub fn is_inside(&self, pos: DVec3) -> bool {
        self.area.is_none_or(|area| match area {
            Area::Box(bounds) => bounds.contains(pos),
            Area::Sphere(center, radius) => center.distance(pos) <= radius,
        })
    }
}

impl Default for Rules {
    fn default() -> Self {
        Self {
            forbidden: Vec::new(),
            has_old_combat: false,
            has_instant_soup: false,
            can_crit: true,
            can_attack: true,
            reacts_to_hits: true,
            always_guards: false,
            guards_edges: true,
            retaliates: true,
            hunts: true,
            blast_weight: 0.0,
            ring_center: None,
            area: None,
            range: 16.0,
            strafe: Strafe::Free,
            cps: 8.0,
            reaction: 4.0,
            crit_chance: 0.5,
            sprint_reset_chance: 0.5,
        }
    }
}
