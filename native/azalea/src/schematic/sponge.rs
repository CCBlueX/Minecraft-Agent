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

use super::{Result, SchematicError, block_state, int};
use azalea::block::BlockState;
use minecraft_agent::math::BlockPos;
use minecraft_agent::skills::StateText;
use rustc_hash::FxHashMap;
use simdnbt::owned::{NbtCompound, NbtTag};

/// @agent claude-opus-5-6
fn state_text(text: &str) -> StateText {
    let (name, values) = text.split_once('[').unwrap_or((text, ""));
    let values = values.trim_end_matches(']').split(',');
    let values = values.filter_map(|value| value.split_once('='));
    let values: Vec<(&str, &str)> = values.collect();
    StateText::new(name.trim_start_matches("minecraft:"), &values)
}

/// @agent claude-opus-5-6
fn indices(data: &[u8]) -> impl Iterator<Item = i32> {
    let mut data = data.iter();
    std::iter::from_fn(move || {
        let (mut value, mut shift) = (0, 0);
        loop {
            let byte = i32::from(*data.next()?);
            value |= (byte & 0x7f) << shift;
            shift += 7;
            if byte & 0x80 == 0 || shift > 28 {
                return Some(value);
            }
        }
    })
}

/// @agent claude-opus-5-6
pub(super) fn read_sponge(root: &NbtCompound) -> Result<Vec<(BlockPos, BlockState)>> {
    let (width, length) = (int(root, "Width")?, int(root, "Length")?);
    let blocks = root.compound("Blocks").unwrap_or(root);
    let names = blocks.compound("Palette");
    let names = names.ok_or(SchematicError::Missing("Palette"))?;
    let data = blocks.byte_array("Data");
    let data = data.or_else(|| blocks.byte_array("BlockData"));
    let data = data.ok_or(SchematicError::Missing("Data"))?;
    let mut palette = FxHashMap::default();
    for (name, index) in names.iter() {
        if let NbtTag::Int(index) = index {
            palette.insert(*index, block_state(&state_text(&name.to_str()))?);
        }
    }
    let layer = (width * length).max(1);
    let cells = (0..).zip(indices(data)).filter_map(|(index, state)| {
        let state = (*palette.get(&state)?)?;
        let (x, z) = (index % width, index % layer / width);
        Some((BlockPos::new(x, index / layer, z), state))
    });
    Ok(cells.collect())
}
