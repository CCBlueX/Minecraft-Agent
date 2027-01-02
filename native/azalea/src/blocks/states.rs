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

use super::kinds::kinds;
use super::shapes::{Shapes, collision_shape, outline_of_plant, outline_shape};
use azalea::block::fluid_state::FluidKind;
use azalea::block::{self, BlockTrait, fluid_state};
use azalea::registry::builtin;
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::TagContents;
use azalea::registry::tags::blocks as tags;
use minecraft_agent::math::Direction;
use minecraft_agent::world::{
    Block, BlockFlag, BlockFlags, BlockKind, BlockState, Fluid, FluidState, Mechanics, Registry,
    VoxelShape,
};
use std::sync::{Arc, LazyLock};

/// @agent claude-opus-5-6
pub fn registry() -> &'static Arc<Registry> {
    static REGISTRY: LazyLock<Arc<Registry>> = LazyLock::new(|| registry_with(&VANILLA_TAGS));
    &REGISTRY
}

/// @agent claude-opus-5-6
pub(super) fn registry_with(tags: &TagContents) -> Arc<Registry> {
    let mut shapes = Shapes::default();
    let mut blocks: Vec<Block> = Vec::new();
    let mut last = None;
    let states = (0..=u32::from(block::BlockState::MAX_ID))
        .filter_map(|id| block::BlockState::try_from(id).ok())
        .map(|state| {
            if last.replace(state.as_block_kind()) != Some(state.as_block_kind()) {
                blocks.push(block(state.to_trait(), tags));
            }
            block_state(state, blocks.len() as u16 - 1, &mut shapes)
        })
        .collect();
    let registry = Registry::new(Mechanics::V26_4_1, blocks, states, shapes.into_shapes());
    Arc::new(registry.expect("azalea's states name their own blocks and shapes"))
}

/// @agent claude-opus-5-6
fn block(block: &dyn BlockTrait, tags: &TagContents) -> Block {
    let behavior = block.behavior();
    let kinds = kinds(block.as_block_kind(), block.id(), tags);
    let is_bed = kinds.contains(BlockKind::Bed) && block.id() != "straw_bed";
    let is_springy = is_bed || block.id() == "shelf_mushroom";
    Block {
        friction: behavior.friction,
        speed_factor: match block.id() {
            "soul_sand" | "honey_block" => 0.4,
            _ => 1.0,
        },
        jump_factor: match block.id() {
            "honey_block" => 0.5,
            _ => behavior.jump_factor,
        },
        bounce_restitution: match block.id() {
            "slime_block" => 1.0,
            _ if is_springy => 0.75,
            _ => 0.0,
        },
        fall_distance_reduction: if is_springy { 0.5 } else { 0.0 },
        kinds,
    }
}

/// @agent claude-opus-5-6
fn block_state(state: block::BlockState, index: u16, shapes: &mut Shapes) -> BlockState {
    let origin = azalea::BlockPos::new(0, 0, 0);
    let collision_shape = shapes.add(collision_shape(state, origin));
    let outline_shape = match outline_of_plant(state) {
        Some(shape) => shapes.push(shape),
        None => shapes.add(outline_shape(state, origin)),
    };
    let support_shape = match state.as_block_kind() {
        builtin::BlockKind::Snow => outline_shape,
        _ => collision_shape,
    };
    BlockState {
        block: index,
        collision_shape,
        outline_shape,
        toggled: toggled(state) as u16,
        flags: flags(state),
        fluid: fluid(state),
        sturdy_faces: sturdy_faces(state, shapes.get(support_shape)),
        facing: match state.as_block_kind() {
            builtin::BlockKind::Hopper => None,
            _ => state.get_property("facing").and_then(direction),
        },
        destroy_speed: state.behavior().destroy_time,
    }
}

/// @agent claude-opus-5-6
fn toggled(state: block::BlockState) -> block::BlockStateIntegerRepr {
    let Some(is_open) = state.get_property("open") else {
        return state.id();
    };
    let mut block = state.boxed();
    let opposite = if is_open == "true" { "false" } else { "true" };
    match block.set_property("open", opposite) {
        Ok(()) => block.as_block_state().id(),
        Err(_) => state.id(),
    }
}

/// @agent claude-opus-5-6
fn flags(state: block::BlockState) -> BlockFlags {
    let block = state.as_block_kind();
    let has = |name: &str, value: &str| state.get_property(name) == Some(value);
    let flags = [
        (BlockFlag::Air, VANILLA_TAGS[tags::AIR].contains(&block)),
        (
            BlockFlag::Replaceable,
            VANILLA_TAGS[tags::REPLACEABLE].contains(&block),
        ),
        (
            BlockFlag::RequiresTool,
            state.behavior().requires_correct_tool_for_drops,
        ),
        (BlockFlag::Open, has("open", "true")),
        (BlockFlag::UpperHalf, has("half", "upper")),
        (BlockFlag::MaxAge, is_max_age(state)),
        (BlockFlag::DragsDown, has("drag", "true")),
        (
            BlockFlag::Unstable,
            has("bottom", "true") && !has("distance", "0"),
        ),
        (
            BlockFlag::Stalagmite,
            has("vertical_direction", "up") && has("thickness", "tip"),
        ),
    ];
    let set: Vec<BlockFlag> = flags
        .into_iter()
        .filter_map(|(flag, is_set)| is_set.then_some(flag))
        .collect();
    BlockFlags::of(&set)
}

/// @agent claude-opus-5-6
fn is_max_age(state: block::BlockState) -> bool {
    let max_age = match state.as_block_kind() {
        builtin::BlockKind::Wheat | builtin::BlockKind::Carrots | builtin::BlockKind::Potatoes => {
            "7"
        }
        builtin::BlockKind::Beetroots
        | builtin::BlockKind::NetherWart
        | builtin::BlockKind::SweetBerryBush => "3",
        builtin::BlockKind::Cocoa => "2",
        _ => return false,
    };
    state.get_property("age") == Some(max_age)
}

/// @agent claude-opus-5-6
fn fluid(state: block::BlockState) -> FluidState {
    let level = match state.as_block_kind() {
        builtin::BlockKind::Water | builtin::BlockKind::Lava => state
            .get_property("level")
            .and_then(|level| level.parse().ok())
            .unwrap_or(0),
        _ => 0,
    };
    let fluid = match fluid_state::FluidState::from(state).kind {
        FluidKind::Empty => return FluidState::default(),
        FluidKind::Water => Fluid::Water,
        FluidKind::Lava => Fluid::Lava,
    };
    FluidState {
        fluid,
        amount: if level < 8 { 8 - level } else { 8 },
        is_source: level == 0,
    }
}

/// @agent claude-opus-5-6
fn sturdy_faces(state: block::BlockState, shape: &VoxelShape) -> u8 {
    match state.as_block_kind() {
        builtin::BlockKind::SoulSand | builtin::BlockKind::Mud | builtin::BlockKind::HoneyBlock => {
            return 0b11_1111;
        }
        builtin::BlockKind::ChorusFlower => return 0,
        leaves if VANILLA_TAGS[tags::LEAVES].contains(&leaves) => return 0,
        _ => {}
    }
    Direction::ALL
        .iter()
        .filter(|direction| shape.is_face_full(**direction))
        .fold(0, |faces, direction| faces | 1 << *direction as u8)
}

/// @agent claude-opus-5-6
fn direction(name: &str) -> Option<Direction> {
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
