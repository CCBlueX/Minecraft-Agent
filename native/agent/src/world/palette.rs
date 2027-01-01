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

use super::section::CELLS;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, thiserror::Error)]
pub enum SectionError {
    #[error("the section ends too early")]
    Short,
    #[error("{0} bits per block")]
    Bits(u8),
    #[error("{0} states in one section")]
    Palette(i32),
    #[error("a cell names entry {0}, which the palette does not have")]
    Entry(u16),
    #[error("state {0} does not exist")]
    State(u32),
    #[error("the section lies outside the height of the world")]
    Outside,
}

/// @agent claude-opus-5-6
#[derive(Debug, PartialEq)]
pub enum Palette {
    Uniform(u16),
    Cells(Box<[u16; CELLS]>),
}

impl Palette {
    pub fn read(mut data: &[u8], states: usize) -> Result<Self, SectionError> {
        let known = |state: u32| match u16::try_from(state) {
            Ok(id) if usize::from(id) < states => Ok(id),
            _ => Err(SectionError::State(state)),
        };
        let &[bits, ..] = data else {
            return Err(SectionError::Short);
        };
        data = &data[1..];
        if bits == 0 {
            return known(read_var_int(&mut data)? as u32).map(Self::Uniform);
        }
        let palette = match bits {
            1..=8 => {
                let count = read_var_int(&mut data)?;
                if !(0..=256).contains(&count) {
                    return Err(SectionError::Palette(count));
                }
                let entries = (0..count)
                    .map(|_| known(read_var_int(&mut data)? as u32))
                    .collect::<Result<Vec<_>, _>>()?;
                Some(entries)
            }
            9..=32 => None,
            _ => return Err(SectionError::Bits(bits)),
        };
        let mut cells = Box::new([0; CELLS]);
        let per_long = 64 / usize::from(bits);
        let longs = CELLS.div_ceil(per_long);
        let Some(storage) = data.get(..longs * 8) else {
            return Err(SectionError::Short);
        };
        let mask = (1 << bits) - 1;
        for (cells, long) in cells.chunks_mut(per_long).zip(storage.as_chunks::<8>().0) {
            let mut long = u64::from_be_bytes(*long);
            for cell in cells {
                let value = long & mask;
                long >>= bits;
                *cell = match &palette {
                    Some(palette) => *palette
                        .get(value as usize)
                        .ok_or(SectionError::Entry(value as u16))?,
                    None => known(value as u32)?,
                };
            }
        }
        Ok(Self::Cells(cells))
    }
}

/// @agent claude-opus-5-6
fn read_var_int(data: &mut &[u8]) -> Result<i32, SectionError> {
    let mut value = 0;
    for shift in (0..35).step_by(7) {
        let (&byte, rest) = data.split_first().ok_or(SectionError::Short)?;
        *data = rest;
        value |= i32::from(byte & 127) << shift;
        if byte & 128 == 0 {
            return Ok(value);
        }
    }
    Err(SectionError::Short)
}
