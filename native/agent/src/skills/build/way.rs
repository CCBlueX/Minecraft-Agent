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

use super::StateText;
use crate::math::{Axis, Direction};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Way {
    pub faces: [bool; 6],
    pub look: Option<Direction>,
    pub is_steep: bool,
    pub upper: Option<bool>,
    pub lean: Option<Direction>,
    pub is_stacked: bool,
}

impl Way {
    pub const ANY: Self = Self {
        faces: [true; 6],
        look: None,
        is_steep: false,
        upper: None,
        lean: None,
        is_stacked: false,
    };

    pub fn on(faces: impl Fn(Direction) -> bool) -> Self {
        Self {
            faces: Direction::ALL.map(faces),
            ..Self::ANY
        }
    }

    pub fn looking(look: Direction) -> Self {
        Self {
            look: Some(look),
            ..Self::ANY
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn direction(name: &str) -> Option<Direction> {
    Some(match name {
        "down" => Direction::Down,
        "up" => Direction::Up,
        "north" => Direction::North,
        "south" => Direction::South,
        "west" => Direction::West,
        "east" => Direction::East,
        _ => return None,
    })
}

/// @agent claude-opus-5-6
fn clockwise(side: Direction) -> Direction {
    match side {
        Direction::North => Direction::East,
        Direction::East => Direction::South,
        Direction::South => Direction::West,
        Direction::West => Direction::North,
        side => side,
    }
}

/// @agent claude-opus-5-6
fn is_on_wall(name: &str) -> bool {
    let is_wall = name.starts_with("wall_") || name.contains("_wall_");
    let sticks = [
        "ladder",
        "end_rod",
        "lightning_rod",
        "tripwire_hook",
        "cocoa",
    ];
    let is_grown = name.ends_with("_bud") || name.ends_with("amethyst_cluster");
    is_wall || is_grown || sticks.contains(&name) || name.ends_with("shulker_box")
}

/// @agent claude-opus-5-6
fn faces_player(name: &str) -> bool {
    let along = ["campfire", "soul_campfire", "calibrated_sculk_sensor"];
    let is_along = ["_door", "_bed", "_stairs", "_fence_gate"]
        .iter()
        .any(|end| name.ends_with(end));
    !is_along && !along.contains(&name)
}

/// @agent claude-opus-5-6
pub fn ways(state: &StateText) -> Vec<Way> {
    let name = &*state.name;
    let facing = state.get("facing").and_then(direction);
    let is_top = match state.get("half").or_else(|| state.get("type")) {
        Some("top") => Some(true),
        Some("bottom") => Some(false),
        _ => None,
    };
    let on = |side: Direction| Way::on(|face| face == side);
    if let Some(axis) = state.get("axis") {
        let axis = match axis {
            "x" => Axis::X,
            "y" => Axis::Y,
            _ => Axis::Z,
        };
        return vec![Way::on(|face| face.axis() == axis)];
    }
    if name.ends_with("_slab") {
        let upper = Some(is_top.unwrap_or(false));
        return vec![Way { upper, ..Way::ANY }];
    }
    if let Some(hanging) = state.get("hanging") {
        let face = if hanging == "true" {
            Direction::Down
        } else {
            Direction::Up
        };
        return vec![on(face)];
    }
    let Some(facing) = facing else {
        let needs_floor = name.ends_with("torch") || name.ends_with("_sign");
        return vec![if needs_floor {
            on(Direction::Up)
        } else {
            Way::ANY
        }];
    };
    if let Some(face) = state.get("face") {
        let look = Some(facing);
        return vec![match face {
            "floor" => Way {
                look,
                ..on(Direction::Up)
            },
            "ceiling" => Way {
                look,
                ..on(Direction::Down)
            },
            _ => on(facing),
        }];
    }
    if is_on_wall(name) {
        return vec![on(facing)];
    }
    if name.ends_with("_trapdoor") {
        let end = if is_top == Some(true) {
            Direction::Down
        } else {
            Direction::Up
        };
        let look = Some(facing.opposite());
        return vec![
            Way {
                upper: is_top,
                ..on(facing)
            },
            Way { look, ..on(end) },
        ];
    }
    if name.ends_with("_door") {
        let right = clockwise(facing);
        let lean = match state.get("hinge") {
            Some("right") => right,
            _ => right.opposite(),
        };
        let look = Some(facing);
        return vec![Way {
            look,
            lean: Some(lean),
            ..on(Direction::Up)
        }];
    }
    match name {
        "hopper" if facing == Direction::Down => {
            return vec![Way::on(|face| face.axis() == Axis::Y)];
        }
        "hopper" => return vec![on(facing.opposite())],
        "anvil" | "chipped_anvil" | "damaged_anvil" => {
            return vec![Way::looking(clockwise(facing).opposite())];
        }
        _ => {}
    }
    let is_steep = matches!(
        name,
        "piston" | "sticky_piston" | "dispenser" | "dropper" | "barrel" | "observer"
    );
    let look = match name {
        "observer" => facing,
        _ if faces_player(name) => facing.opposite(),
        _ => facing,
    };
    vec![Way {
        is_steep,
        upper: is_top,
        ..Way::looking(look)
    }]
}
