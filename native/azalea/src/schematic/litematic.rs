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
use minecraft_agent::math::{BlockPos, IVec3};
use minecraft_agent::skills::StateText;
use simdnbt::owned::{NbtCompound, NbtTag};

/// @agent claude-opus-5-6
fn vector(region: &NbtCompound, name: &'static str) -> Result<IVec3> {
    let vector = region.compound(name);
    let vector = vector.ok_or(SchematicError::Missing(name))?;
    Ok(IVec3::new(
        int(vector, "x")?,
        int(vector, "y")?,
        int(vector, "z")?,
    ))
}

/// @agent claude-opus-5-6
fn state_text(state: &NbtCompound) -> Result<StateText> {
    let name = state
        .string("Name")
        .ok_or(SchematicError::Missing("Name"))?;
    let name = name.to_str();
    let values = state.compound("Properties").into_iter().flat_map(|values| {
        values.iter().filter_map(|(key, value)| match value {
            NbtTag::String(value) => Some((key.to_str().into(), value.to_str().into())),
            _ => None,
        })
    });
    Ok(StateText {
        name: name.trim_start_matches("minecraft:").into(),
        values: values.collect(),
    })
}

/// @agent claude-opus-5-6
fn entry(words: &[i64], bits: usize, index: usize) -> usize {
    let start = index * bits;
    let (word, shift) = (start / 64, start % 64);
    let at = |word: usize| words.get(word).map_or(0, |word| *word as u64);
    let low = at(word) >> shift;
    let high = match shift + bits > 64 {
        true => at(word + 1) << (64 - shift),
        false => 0,
    };
    ((low | high) & ((1 << bits) - 1)) as usize
}

/// @agent claude-opus-5-6
pub(super) fn read_litematic(regions: &NbtCompound) -> Result<Vec<(BlockPos, BlockState)>> {
    let mut blocks = Vec::new();
    for (_, region) in regions.iter() {
        let NbtTag::Compound(region) = region else {
            continue;
        };
        let (pos, size) = (vector(region, "Position")?, vector(region, "Size")?);
        let corner =
            pos + (size + IVec3::ONE).min(IVec3::ZERO) * IVec3::from(size.cmplt(IVec3::ZERO));
        let size = size.abs();
        let palette = region.list("BlockStatePalette");
        let palette = palette.and_then(|palette| palette.compounds());
        let palette = palette.ok_or(SchematicError::Missing("BlockStatePalette"))?;
        let palette: Vec<Option<BlockState>> = palette
            .iter()
            .map(|state| block_state(&state_text(state)?))
            .collect::<Result<_>>()?;
        let words = region.long_array("BlockStates");
        let words = words.ok_or(SchematicError::Missing("BlockStates"))?;
        let bits = (palette.len().max(2) - 1).ilog2() as usize + 1;
        let cells = (0..size.y).flat_map(|y| {
            (0..size.z).flat_map(move |z| (0..size.x).map(move |x| IVec3::new(x, y, z)))
        });
        for (index, cell) in cells.enumerate() {
            let state = palette.get(entry(words, bits.max(2), index));
            if let Some(Some(state)) = state {
                blocks.push((corner + cell, *state));
            }
        }
    }
    Ok(blocks)
}
