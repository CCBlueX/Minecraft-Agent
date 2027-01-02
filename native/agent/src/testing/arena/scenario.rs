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

use super::kit::{Armor, Kit};
use super::sparring::Sparring;
use crate::math::{BlockPos, DVec3};
use crate::skills::fight::{Fight, Rules};
use crate::skills::void_rescue::VoidRescue;
use crate::skills::{Agent, Personality, SkillLevel};
use crate::testing::{AIR, STONE};
use crate::world::Environment;
use fastrand::Rng;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Ground {
    Platform,
    Walled,
    Island,
    Bridge,
    Ring,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Side {
    Easy,
    Normal,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Scenario {
    pub name: &'static str,
    pub kit: Kit,
    pub ground: Ground,
    pub ours: usize,
    pub theirs: usize,
    pub side: Side,
    pub environment: Environment,
}

impl Ground {
    pub const FLOOR: i32 = 65;

    pub fn state_at(self, pos: BlockPos) -> u16 {
        let (x, z) = (pos.x, pos.z);
        let far = x.abs().max(z.abs());
        let is_floor = pos.y == Self::FLOOR - 1;
        let is_solid = match self {
            Self::Platform => is_floor && far <= 14,
            Self::Walled => {
                let is_wall = far == 15 && (Self::FLOOR..Self::FLOOR + 5).contains(&pos.y);
                is_floor && far <= 15 || is_wall
            }
            Self::Island => is_floor && far <= 7,
            Self::Bridge => {
                let is_pad = (8..=16).contains(&x.abs()) && z.abs() <= 4;
                let is_strip = x.abs() <= 7 && z.abs() <= 1;
                is_floor && (is_pad || is_strip)
            }
            Self::Ring => is_floor && x * x + z * z <= 40,
        };
        if is_solid { STONE } else { AIR }
    }

    pub fn start(self, is_ours: bool, aside: f64) -> DVec3 {
        let apart = match self {
            Self::Platform | Self::Walled => 7.0,
            Self::Island => 4.0,
            Self::Bridge => 12.0,
            Self::Ring => 3.0,
        };
        let x = if is_ours { 0.5 - apart } else { 0.5 + apart };
        DVec3::new(x, f64::from(Self::FLOOR), 0.5 + aside)
    }
}

const FIGHTER: Kit = Kit::new(&[("diamond_sword", 1)]);
const SWORD: Kit = Kit::new(&[("diamond_sword", 1), ("golden_apple", 3)]);
const AXE: Kit = Kit {
    blast_weight: 0.2,
    ..Kit::new(&[
        ("iron_sword", 1),
        ("diamond_axe", 1),
        ("golden_apple", 3),
        ("shield", 1),
    ])
};
const MACE: Kit = Kit {
    blast_weight: 0.8,
    armor: Armor::Netherite,
    ..Kit::new(&[
        ("netherite_sword", 1),
        ("mace", 1),
        ("wind_charge", 64),
        ("golden_apple", 16),
        ("ender_pearl", 16),
        ("netherite_axe", 1),
        ("shield", 1),
        ("totem_of_undying", 2),
    ])
};
const CRYSTAL: Kit = Kit {
    blast_weight: 1.0,
    armor: Armor::Netherite,
    ..Kit::new(&[
        ("netherite_sword", 1),
        ("end_crystal", 64),
        ("obsidian", 64),
        ("respawn_anchor", 64),
        ("glowstone", 64),
        ("golden_apple", 64),
        ("ender_pearl", 16),
        ("totem_of_undying", 6),
    ])
};
const ANCHOR: Kit = Kit {
    blast_weight: 1.0,
    armor: Armor::Netherite,
    ..Kit::new(&[
        ("totem_of_undying", 1),
        ("totem_of_undying", 1),
        ("totem_of_undying", 1),
        ("netherite_sword", 1),
        ("respawn_anchor", 64),
        ("glowstone", 64),
        ("golden_apple", 64),
    ])
};
const DIAMOND_SMP: Kit = Kit {
    blast_weight: 0.4,
    ..Kit::new(&[
        ("diamond_sword", 1),
        ("diamond_axe", 1),
        ("cobweb", 16),
        ("oak_planks", 64),
        ("golden_apple", 6),
        ("water_bucket", 1),
        ("shield", 1),
    ])
};
const UHC: Kit = Kit {
    blast_weight: 0.6,
    ..Kit::new(&[
        ("diamond_sword", 1),
        ("diamond_axe", 1),
        ("bow", 1),
        ("arrow", 16),
        ("cobweb", 16),
        ("water_bucket", 1),
        ("water_bucket", 1),
        ("lava_bucket", 1),
        ("lava_bucket", 1),
        ("oak_log", 64),
        ("golden_apple", 6),
        ("shield", 1),
    ])
};
const POT: Kit = Kit {
    blast_weight: 0.4,
    has_old_combat: true,
    ..Kit::new(&[
        ("diamond_sword", 1),
        ("strong_healing", 16),
        ("strong_strength", 2),
        ("strong_swiftness", 2),
        ("cooked_beef", 16),
    ])
};
const SOUP: Kit = Kit {
    has_old_combat: true,
    has_instant_soup: true,
    ..Kit::new(&[("diamond_sword", 1), ("mushroom_stew", 35)])
};
const CLASSIC: Kit = Kit {
    blast_weight: 0.2,
    ..Kit::new(&[
        ("iron_sword", 1),
        ("bow", 1),
        ("fishing_rod", 1),
        ("arrow", 16),
        ("golden_apple", 3),
    ])
};
const SUMO: Kit = Kit {
    armor: Armor::None,
    is_harmless: true,
    ..Kit::new(&[])
};
const BLOCKS: Kit = Kit::new(&[
    ("iron_sword", 1),
    ("oak_planks", 64),
    ("golden_apple", 3),
    ("ender_pearl", 1),
]);

impl Scenario {
    const fn new(name: &'static str, kit: Kit) -> Self {
        Self {
            name,
            kit,
            ground: Ground::Platform,
            ours: 1,
            theirs: 1,
            side: Side::Normal,
            environment: Environment {
                is_dark_outside: false,
                can_sleep: true,
                respawn_anchor_works: false,
                water_evaporates: false,
                day_ticks: 24_000,
            },
        }
    }

    const fn on(self, ground: Ground) -> Self {
        Self { ground, ..self }
    }

    const fn against(self, theirs: usize, side: Side) -> Self {
        Self {
            theirs,
            side,
            ..self
        }
    }

    pub const ALL: [Self; 23] = [
        Self::new("fighter_1v1", FIGHTER),
        Self::new("sword_1v1", SWORD),
        Self::new("axe_1v1", AXE),
        Self::new("mace_1v1", MACE),
        Self::new("crystal_1v1", CRYSTAL),
        Self::new("anchor_1v1", ANCHOR),
        Self::new("diamond_smp_1v1", DIAMOND_SMP),
        Self::new("uhc_1v1", UHC),
        Self::new("pot_1v1", POT),
        Self::new("soup_1v1", SOUP),
        Self::new("classic_1v1", CLASSIC),
        Self::new("sumo_1v1", SUMO).on(Ground::Ring),
        Self::new("bridge_1v1", BLOCKS).on(Ground::Bridge),
        Self::new("sword_1v2_easy", SWORD).against(2, Side::Easy),
        Self::new("sword_1v2", SWORD).against(2, Side::Normal),
        Self::new("sword_1v3_easy", SWORD).against(3, Side::Easy),
        Self::new("sword_1v3", SWORD).against(3, Side::Normal),
        Self::new("sword_1v2_walled", SWORD)
            .on(Ground::Walled)
            .against(2, Side::Normal),
        Self::new("sword_1v3_walled", SWORD)
            .on(Ground::Walled)
            .against(3, Side::Normal),
        Self::new("axe_1v2", AXE).against(2, Side::Normal),
        Self::new("soup_1v2", SOUP).against(2, Side::Normal),
        Self::new("sumo_1v2_easy", SUMO)
            .on(Ground::Ring)
            .against(2, Side::Easy),
        Self::new("blocks_1v2_island", BLOCKS)
            .on(Ground::Island)
            .against(2, Side::Normal),
    ];

    pub fn named(name: &str) -> Option<Self> {
        Self::ALL.into_iter().find(|scenario| scenario.name == name)
    }

    pub(super) fn train(&self, agent: &Agent, is_ours: bool, random: &mut Rng) {
        let ours = self.ours as i32;
        let is_opponent = move |id: i32| (id < ours) != is_ours;
        agent.tasks(|tasks| {
            tasks.push(VoidRescue::default());
            if !is_ours {
                let skill_level = match self.side {
                    Side::Easy => SkillLevel::EASY,
                    Side::Normal => SkillLevel::NORMAL,
                };
                let sparring = Sparring::new(
                    skill_level,
                    self.kit.has_old_combat,
                    random.fork(),
                    is_opponent,
                );
                tasks.push(sparring);
                return;
            }
            let mut fight = Fight::new(SkillLevel::HARD, random.u64(..));
            fight.personality = Personality::roll(random);
            fight.rules = Rules {
                range: 48.0,
                has_old_combat: self.kit.has_old_combat,
                has_instant_soup: self.kit.has_instant_soup,
                blast_weight: self.kit.blast_weight,
                can_crit: !self.kit.is_harmless,
                ring_center: (self.ground == Ground::Ring)
                    .then(|| DVec3::new(0.5, f64::from(Ground::FLOOR), 0.5)),
                ..Rules::default()
            };
            fight.hunt(move |entity| entity.living.is_some() && is_opponent(entity.id));
            tasks.push(fight);
        });
    }
}
