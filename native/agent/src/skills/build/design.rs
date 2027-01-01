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

use super::{Palette, StateText, Way, ways};
use crate::item::{Catalog, Item};
use crate::math::Direction;

const USED: [&str; 3] = ["open", "delay", "mode"];
const GIVEN: [&str; 32] = [
    "north",
    "south",
    "east",
    "west",
    "up",
    "down",
    "waterlogged",
    "powered",
    "power",
    "lit",
    "occupied",
    "in_wall",
    "distance",
    "persistent",
    "attached",
    "triggered",
    "snowy",
    "instrument",
    "note",
    "extended",
    "enabled",
    "age",
    "moisture",
    "has_book",
    "bottom",
    "signal_fire",
    "rotation",
    "locked",
    "disarmed",
    "stage",
    "level",
    "honey_level",
];

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Design {
    pub state: u16,
    pub item: Item,
    pub ways: Vec<Way>,
    pub is_fixed: bool,
    placed: Vec<u16>,
    finished: Vec<u16>,
    halves: Vec<u16>,
}

/// @agent claude-opus-5-6
fn is_placed(text: &StateText, other: &StateText) -> bool {
    let is_shape = |key: &str| key == "shape" || key == "type" && text.name.ends_with("chest");
    let mut values = text.values.iter();
    values.all(|(key, value)| {
        let is_free = GIVEN.contains(&&**key) || USED.contains(&&**key) || is_shape(key);
        is_free || other.get(key) == Some(value)
    })
}

/// @agent claude-opus-5-6
fn item_name(name: &str) -> String {
    match name {
        "redstone_wire" => "redstone".into(),
        "tripwire" => "string".into(),
        "wheat" => "wheat_seeds".into(),
        "carrots" => "carrot".into(),
        "potatoes" => "potato".into(),
        "beetroots" => "beetroot_seeds".into(),
        _ => name.replacen("wall_", "", 1),
    }
}

impl Design {
    pub fn is_part(text: &StateText) -> bool {
        text.get("half") == Some("upper") || text.get("part") == Some("head")
    }

    pub fn new(palette: &Palette, catalog: &Catalog, state: u16) -> Option<Self> {
        let text = palette.get(state)?;
        let item = catalog
            .item(&text.name)
            .or_else(|| catalog.item(&item_name(&text.name)))?;
        let all = palette.states_of(&text.name);
        let texts = all.filter_map(|id| Some((id, palette.get(id)?)));
        let placed: Vec<(u16, &StateText)> = texts
            .clone()
            .filter(|(_, other)| is_placed(text, other))
            .collect();
        let is_used_like =
            |other: &StateText| USED.iter().all(|key| other.get(key) == text.get(key));
        let finished = placed.iter().filter(|(_, other)| is_used_like(other));
        let is_double = text.get("type") == Some("double");
        let halves = texts.filter(|(_, other)| is_double && other.get("type") == Some("bottom"));
        let is_fixed = is_attached(&text.name);
        Some(Self {
            state,
            item,
            ways: ways(text),
            is_fixed,
            finished: finished.map(|(id, _)| *id).collect(),
            placed: placed.into_iter().map(|(id, _)| id).collect(),
            halves: halves.map(|(id, _)| id).collect(),
        })
    }

    pub fn is_placed(&self, state: u16) -> bool {
        self.placed.contains(&state)
    }

    pub fn is_finished(&self, state: u16) -> bool {
        self.finished.contains(&state)
    }

    pub fn is_double(&self) -> bool {
        !self.halves.is_empty()
    }

    pub fn is_half(&self, state: u16) -> bool {
        self.halves.contains(&state)
    }

    pub fn ways_on(&self, state: u16) -> Vec<Way> {
        if !self.is_half(state) {
            return self.ways.clone();
        }
        vec![Way {
            is_stacked: true,
            ..Way::on(|face| face == Direction::Up)
        }]
    }
}

/// @agent claude-opus-5-6
fn is_attached(name: &str) -> bool {
    let ends = [
        "torch",
        "_door",
        "_button",
        "_sign",
        "_carpet",
        "_pressure_plate",
        "_bed",
        "rail",
        "_sapling",
        "_banner",
    ];
    let names = [
        "ladder",
        "lever",
        "lantern",
        "soul_lantern",
        "flower_pot",
        "vine",
        "redstone_wire",
    ];
    names.contains(&name) || ends.iter().any(|end| name.ends_with(end))
}
