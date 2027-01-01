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

use crate::world::{Palette, SectionError};
use rstest::rstest;

/// @agent claude-opus-5-6
fn packed(bits: u8, palette: &[u8], values: impl Fn(usize) -> u64) -> Vec<u8> {
    let mut data = vec![bits];
    data.extend_from_slice(palette);
    let per_long = 64 / usize::from(bits);
    for start in (0..4096).step_by(per_long) {
        let long = (start..(start + per_long).min(4096))
            .enumerate()
            .fold(0, |long, (at, index)| {
                long | values(index) << (at * usize::from(bits))
            });
        data.extend_from_slice(&long.to_be_bytes());
    }
    data
}

/// @agent claude-opus-5-6
#[rstest]
#[case(4, &[3, 0, 9, 172, 2], [0, 9, 300])]
#[case(5, &[3, 0, 9, 172, 2], [0, 9, 300])]
#[case(15, &[], [0, 1, 2])]
fn reads_cells(#[case] bits: u8, #[case] palette: &[u8], #[case] states: [u16; 3]) {
    let data = packed(bits, palette, |index| index as u64 % 3);
    let Ok(Palette::Cells(cells)) = Palette::read(&data, 400) else {
        panic!("the section has cells");
    };
    assert!(
        cells
            .iter()
            .enumerate()
            .all(|(index, cell)| *cell == states[index % 3])
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&[0, 9], Ok(Palette::Uniform(9)))]
#[case(&[], Err(SectionError::Short))]
#[case(&[0], Err(SectionError::Short))]
#[case(&[0, 9, 9], Ok(Palette::Uniform(9)))]
#[case(&[0, 172, 2], Err(SectionError::State(300)))]
#[case(&[4, 1, 0, 0], Err(SectionError::Short))]
#[case(&[60], Err(SectionError::Bits(60)))]
fn reads_or_refuses(#[case] data: &[u8], #[case] expected: Result<Palette, SectionError>) {
    assert_eq!(Palette::read(data, 300), expected);
}

/// @agent claude-opus-5-6
#[test]
fn refuses_entries_outside_the_palette() {
    let data = packed(4, &[1, 0], |index| u64::from(index == 77) * 5);
    assert_eq!(Palette::read(&data, 300), Err(SectionError::Entry(5)));
}
