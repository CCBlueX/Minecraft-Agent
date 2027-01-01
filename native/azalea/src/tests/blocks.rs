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

use crate::blocks::registry;
use azalea::block;
use minecraft_agent::world::{Block, BlockState, VoxelShape};
use std::path::Path;
use std::{env, fs};

const OTHER_GRIDS: [&str; 4] = ["piston_head", "anvil", "chipped_anvil", "damaged_anvil"];

/// @agent claude-opus-5-6
#[test]
fn the_blocks_are_those_of_the_game() {
    let registry = registry();
    let mut states = vec![Vec::new(); registry.blocks().len()];
    let mut names = vec![""; registry.blocks().len()];
    for (id, state) in registry.states().iter().enumerate() {
        states[usize::from(state.block)].push(text(state));
        let azalea = block::BlockState::try_from(id as u32).expect("the registry has its states");
        names[usize::from(state.block)] = azalea.to_trait().id();
    }
    let blocks: Vec<String> = registry
        .blocks()
        .iter()
        .zip(&states)
        .zip(names)
        .map(|((block, states), name)| format!("{name} {} {:016x}", factors(block), digest(states)))
        .collect();
    if let Ok(folder) = env::var("BLOCK_RECORDS") {
        let folder = Path::new(&folder);
        fs::write(folder.join("blocks.txt"), blocks.join("\n") + "\n").expect("a folder");
        fs::write(folder.join("states.txt"), states.concat().join("\n") + "\n").expect("a folder");
    }
    let game: Vec<&str> = include_str!("../../testdata/blocks.txt").lines().collect();
    assert_eq!(game.len(), blocks.len());
    let other: Vec<&str> = blocks
        .iter()
        .zip(game)
        .filter(|(block, game)| block != game)
        .filter_map(|(block, _)| block.split(' ').next())
        .collect();
    assert_eq!(other, OTHER_GRIDS);
}

/// @agent claude-opus-5-6
fn factors(block: &Block) -> String {
    format!(
        "{:x} {:x} {:x} {:x} {:x} {:x}",
        block.kinds.0,
        block.friction.to_bits(),
        block.speed_factor.to_bits(),
        block.jump_factor.to_bits(),
        block.bounce_restitution.to_bits(),
        block.fall_distance_reduction.to_bits(),
    )
}

/// @agent claude-opus-5-6
fn text(state: &BlockState) -> String {
    let facing = state
        .facing
        .map_or("-".to_owned(), |facing| (facing as u8).to_string());
    format!(
        "{} {:x} {}:{}:{} {:x} {facing} {:x} {} {}",
        state.toggled,
        state.flags.0,
        state.fluid.fluid as u8,
        state.fluid.amount,
        state.fluid.is_source,
        state.sturdy_faces,
        state.destroy_speed.to_bits(),
        shape(registry().shape(state.collision_shape)),
        shape(registry().shape(state.outline_shape)),
    )
}

/// @agent claude-opus-5-6
fn shape(shape: &VoxelShape) -> String {
    let coords = [0, 1, 2].map(|axis| {
        let edges = shape
            .coords(axis)
            .iter()
            .map(|at| format!("{:x}", at.to_bits()));
        edges.collect::<Vec<_>>().join(",")
    });
    let full: String = shape
        .full()
        .iter()
        .map(|full| if *full { '1' } else { '0' })
        .collect();
    format!("{}/{full}", coords.join("/"))
}

/// @agent claude-opus-5-6
fn digest(lines: &[String]) -> u64 {
    lines
        .join("\n")
        .bytes()
        .fold(0xcbf2_9ce4_8422_2325, |hash, byte| {
            (hash ^ u64::from(byte)).wrapping_mul(0x100_0000_01b3)
        })
}
