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

use crate::item::Catalog;
use crate::math::{DVec3, block_pos};
use crate::skills::Entity;
use crate::skills::shoot::Launcher;
use crate::world::Region;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Menace {
    Brawler,
    Spider,
    Archer,
    Creeper,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Hostile {
    pub id: i32,
    pub kind: u16,
    pub menace: Menace,
    pub pos: DVec3,
    pub distance: f64,
}

impl Menace {
    /// How a mob attacks, `None` for one that leaves players alone.
    pub fn of(entity: &Entity, catalog: &Catalog) -> Option<Self> {
        let living = entity.living.as_ref().filter(|living| living.is_enemy)?;
        Some(match catalog.entity_name(entity.kind) {
            "creeper" => Self::Creeper,
            "zombie" | "husk" | "zombie_villager" | "zombified_piglin" => Self::Brawler,
            "spider" | "cave_spider" => Self::Spider,
            "witch" | "evoker" | "breeze" | "blaze" | "ghast" | "shulker" | "guardian"
            | "elder_guardian" | "wither" => Self::Archer,
            "frostbite" if catalog.name(living.main_hand.item) == "ice_ball" => Self::Archer,
            _ if Launcher::of(&living.main_hand, catalog).is_some() => Self::Archer,
            _ => Self::Brawler,
        })
    }

    pub fn range(self, is_dark: bool) -> f64 {
        match self {
            Self::Brawler => 8.0,
            Self::Spider if is_dark => 8.0,
            Self::Spider => 3.0,
            Self::Archer => 16.0,
            Self::Creeper => 7.0,
        }
    }
}

/// @agent claude-opus-5-6
pub fn sees(region: &Region, eye: DVec3, point: DVec3) -> bool {
    let way = point - eye;
    let steps = (way.length() * 4.0).ceil().max(1.0) as u32;
    (0..steps).all(|step| {
        let pos = block_pos(eye + way * (f64::from(step) / f64::from(steps)));
        !region.collision_shape(pos).is_block()
    })
}

impl Hostile {
    pub fn around(
        region: &Region,
        catalog: &Catalog,
        eye: DVec3,
        entities: &[Entity],
        radius: f64,
    ) -> Vec<Self> {
        let hostiles = entities.iter().filter_map(|entity| {
            let menace = Menace::of(entity, catalog)?;
            let is_alive = entity.living.as_ref()?.health > 0.0;
            let nearest = eye.clamp(entity.bounds.min, entity.bounds.max);
            let distance = eye.distance(nearest);
            let head = entity.pos.with_y(entity.bounds.max.y - 0.2);
            let is_near = is_alive && distance < radius;
            (is_near && (sees(region, eye, head) || sees(region, eye, nearest))).then_some(Self {
                id: entity.id,
                kind: entity.kind,
                menace,
                pos: entity.pos,
                distance,
            })
        });
        let mut hostiles: Vec<Self> = hostiles.collect();
        hostiles.sort_by(|one, other| one.distance.total_cmp(&other.distance));
        hostiles
    }
}
