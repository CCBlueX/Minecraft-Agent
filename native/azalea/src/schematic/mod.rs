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

mod litematic;
mod sponge;

use crate::blocks::palette;
use azalea::block::BlockState;
use flate2::read::GzDecoder;
use litematic::read_litematic;
use minecraft_agent::math::BlockPos;
use minecraft_agent::skills::StateText;
use simdnbt::owned::{self, NbtCompound};
use sponge::read_sponge;
use std::fs;
use std::io::{self, Cursor, Read};
use std::path::Path;

/// @agent claude-opus-5-6
#[derive(Debug, thiserror::Error)]
pub enum SchematicError {
    #[error(transparent)]
    Io(#[from] io::Error),
    #[error(transparent)]
    Nbt(#[from] simdnbt::Error),
    #[error("{0} is missing")]
    Missing(&'static str),
    #[error("{0} is no block of this version")]
    UnknownBlock(Box<str>),
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Schematic {
    pub blocks: Vec<(BlockPos, BlockState)>,
}

/// @agent claude-opus-5-6
type Result<T> = std::result::Result<T, SchematicError>;

impl Schematic {
    pub fn open(path: impl AsRef<Path>) -> Result<Self> {
        Self::read(&fs::read(path)?)
    }

    pub fn read(bytes: &[u8]) -> Result<Self> {
        let mut nbt = Vec::new();
        if bytes.starts_with(&[0x1f, 0x8b]) {
            GzDecoder::new(bytes).read_to_end(&mut nbt)?;
        } else {
            nbt.extend_from_slice(bytes);
        }
        let root = owned::read(&mut Cursor::new(&nbt))?;
        let root = match root {
            owned::Nbt::Some(root) => root.as_compound(),
            owned::Nbt::None => return Err(SchematicError::Missing("the root")),
        };
        let blocks = match root.compound("Regions") {
            Some(regions) => read_litematic(regions)?,
            None => read_sponge(root.compound("Schematic").unwrap_or(&root))?,
        };
        let min = blocks.iter().map(|(pos, _)| *pos).reduce(BlockPos::min);
        let min = min.unwrap_or_default();
        let blocks = blocks.into_iter().map(|(pos, state)| (pos - min, state));
        Ok(Self {
            blocks: blocks.collect(),
        })
    }

    pub fn at(&self, corner: BlockPos) -> impl Iterator<Item = (BlockPos, BlockState)> {
        let blocks = self.blocks.iter();
        blocks.map(move |(pos, state)| (corner + *pos, *state))
    }
}

/// @agent claude-opus-5-6
fn block_state(text: &StateText) -> Result<Option<BlockState>> {
    if matches!(
        &*text.name,
        "air" | "cave_air" | "void_air" | "structure_void"
    ) {
        return Ok(None);
    }
    let unknown = || SchematicError::UnknownBlock(text.name.clone());
    let id = palette().find(text).ok_or_else(unknown)?;
    let state = BlockState::try_from(u32::from(id)).map_err(|()| unknown())?;
    Ok(Some(state))
}

/// @agent claude-opus-5-6
fn int(compound: &NbtCompound, name: &'static str) -> Result<i32> {
    let short = || compound.short(name).map(|value| i32::from(value as u16));
    let value = compound.int(name).or_else(short);
    value.ok_or(SchematicError::Missing(name))
}
