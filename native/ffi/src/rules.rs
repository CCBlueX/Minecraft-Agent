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

use crate::error::Error;
use crate::registry::value;
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::skills::fight::{self, Area, Skill, Strafe};
use minecraft_agent::skills::{self, FightingStyle, Personality, Proficiency};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct SkillLevel {
    pub cps: f64,
    pub aim: f64,
    pub reaction: f64,
    pub noise: f64,
    pub strength: f64,
    pub technique: f64,
    pub reach: f64,
    pub spread: f64,
    pub miss: f64,
    pub strafe: f64,
    pub melee: [f64; 4],
    pub blast: [f64; 4],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Rules {
    pub blast_weight: f64,
    pub range: f64,
    pub cps: f64,
    pub reaction: f64,
    pub crit_chance: f64,
    pub sprint_reset_chance: f64,
    pub patience: f64,
    pub ring_center: [f64; 3],
    pub area_min: [f64; 3],
    pub area_max: [f64; 3],
    pub skills: u32,
    pub style: u8,
    pub strafe: u8,
    pub area: u8,
    pub has_ring: u8,
    pub has_old_combat: u8,
    pub has_instant_soup: u8,
    pub can_crit: u8,
    pub can_attack: u8,
    pub reacts_to_hits: u8,
    pub always_guards: u8,
    pub guards_edges: u8,
    pub retaliates: u8,
    pub hunts: u8,
    pub reserved: [u8; 7],
}

/// @agent claude-opus-5-6
const SKILLS: [Option<Skill>; 24] = [
    Some(Skill::Totem),
    Some(Skill::Guard),
    Some(Skill::ShieldBreak),
    Some(Skill::GoldenApple),
    None,
    Some(Skill::BlockPearl),
    Some(Skill::WaterClutch),
    Some(Skill::MaceSmash),
    Some(Skill::Pearl),
    Some(Skill::Cobweb),
    Some(Skill::Crystal),
    Some(Skill::Anchor),
    Some(Skill::Bow),
    None,
    Some(Skill::Rod),
    Some(Skill::Throw),
    Some(Skill::PotHeal),
    Some(Skill::PotBuff),
    Some(Skill::Soup),
    Some(Skill::WebEscape),
    Some(Skill::Drain),
    Some(Skill::LavaTap),
    None,
    None,
];

/// @agent claude-opus-5-6
fn proficiency([chance, cooldown, slowness, placement]: [f64; 4]) -> Proficiency {
    Proficiency {
        chance,
        cooldown,
        slowness,
        placement,
    }
}

impl From<&SkillLevel> for skills::SkillLevel {
    fn from(level: &SkillLevel) -> Self {
        Self {
            cps: level.cps,
            aim: level.aim,
            reaction: level.reaction,
            noise: level.noise,
            strength: level.strength,
            technique: level.technique,
            reach: level.reach,
            spread: level.spread,
            miss: level.miss,
            strafe: level.strafe,
            place_pause: Self::NORMAL.place_pause,
            melee: proficiency(level.melee),
            blast: proficiency(level.blast),
        }
    }
}

impl TryFrom<&Rules> for fight::Rules {
    type Error = Error;

    fn try_from(rules: &Rules) -> Result<Self, Error> {
        let (min, max) = (
            DVec3::from_array(rules.area_min),
            DVec3::from_array(rules.area_max),
        );
        let skills = SKILLS.iter().enumerate();
        let forbidden = skills.filter(|(index, _)| rules.skills >> index & 1 == 0);
        Ok(Self {
            forbidden: forbidden.filter_map(|(_, skill)| *skill).collect(),
            has_old_combat: rules.has_old_combat != 0,
            has_instant_soup: rules.has_instant_soup != 0,
            can_crit: rules.can_crit != 0,
            can_attack: rules.can_attack != 0,
            reacts_to_hits: rules.reacts_to_hits != 0,
            always_guards: rules.always_guards != 0,
            guards_edges: rules.guards_edges != 0,
            retaliates: rules.retaliates != 0,
            hunts: rules.hunts != 0,
            blast_weight: rules.blast_weight,
            ring_center: (rules.has_ring != 0).then(|| DVec3::from_array(rules.ring_center)),
            area: match rules.area {
                0 => None,
                1 => Some(Area::Box(Aabb::new(min, max))),
                2 => Some(Area::Sphere(min, max.x)),
                other => {
                    return Err(Error::Value {
                        what: "area",
                        value: other.into(),
                    });
                }
            },
            range: rules.range,
            strafe: value("strafe", rules.strafe, Strafe::from_repr(rules.strafe))?,
            cps: rules.cps,
            reaction: rules.reaction,
            crit_chance: rules.crit_chance,
            sprint_reset_chance: rules.sprint_reset_chance,
        })
    }
}

impl Rules {
    pub fn personality(&self) -> Result<Personality, Error> {
        let style = FightingStyle::from_repr(self.style);
        Ok(Personality {
            patience: self.patience,
            fighting: value("fighting style", self.style, style)?,
            ..Personality::BALANCED
        })
    }
}
