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

use super::house;
use super::places::{build_places, text_at};
use crate::{Schematic, SchematicError};
use azalea::block::BlockState;
use flate2::Compression;
use flate2::write::GzEncoder;
use minecraft_agent::math::{BlockPos, IVec3};
use rstest::rstest;
use simdnbt::owned::{BaseNbt, NbtCompound, NbtList, NbtTag};
use std::io::Write;
use std::{env, fs, process};

/// @agent claude-opus-5-6
type Cells = Vec<(BlockPos, BlockState)>;

/// @agent claude-opus-5-6
fn compound(values: Vec<(&str, NbtTag)>) -> NbtCompound {
    let values = values.into_iter();
    NbtCompound::from_values(values.map(|(name, tag)| (name.into(), tag)).collect())
}

/// @agent claude-opus-5-6
fn vector(vector: IVec3) -> NbtTag {
    NbtTag::Compound(compound(vec![
        ("x", NbtTag::Int(vector.x)),
        ("y", NbtTag::Int(vector.y)),
        ("z", NbtTag::Int(vector.z)),
    ]))
}

/// @agent claude-opus-5-6
fn grid(cells: &Cells) -> (IVec3, Vec<BlockState>, Vec<usize>) {
    let min = cells.iter().map(|(pos, _)| *pos).reduce(IVec3::min);
    let max = cells.iter().map(|(pos, _)| *pos).reduce(IVec3::max);
    let (min, max) = (min.expect("blocks"), max.expect("blocks"));
    let size = max - min + IVec3::ONE;
    let mut palette = vec![BlockState::AIR];
    let mut indices = vec![0; (size.x * size.y * size.z) as usize];
    for (pos, state) in cells {
        let known = palette.iter().position(|other| other == state);
        let index = known.unwrap_or_else(|| {
            palette.push(*state);
            palette.len() - 1
        });
        let at = *pos - min;
        indices[((at.y * size.z + at.z) * size.x + at.x) as usize] = index;
    }
    (size, palette, indices)
}

/// @agent claude-opus-5-6
fn litematic(cells: &Cells, is_backwards: bool) -> NbtCompound {
    let (size, palette, indices) = grid(cells);
    let bits = (palette.len() - 1).ilog2() as usize + 1;
    let mut words = vec![0u64; (indices.len() * bits).div_ceil(64)];
    for (index, state) in indices.iter().enumerate() {
        for bit in 0..bits {
            let at = index * bits + bit;
            words[at / 64] |= ((*state as u64 >> bit) & 1) << (at % 64);
        }
    }
    let states = palette.iter().map(|state| {
        let text = text_at(*state);
        let (name, values) = text.split_once('[').expect("values");
        let values = values.trim_end_matches(']').split(',');
        let values = values.filter_map(|value| value.split_once('='));
        let values = values.map(|(key, value)| (key, NbtTag::String(value.into())));
        compound(vec![
            (
                "Name",
                NbtTag::String(format!("minecraft:{name}").as_str().into()),
            ),
            ("Properties", NbtTag::Compound(compound(values.collect()))),
        ])
    });
    let (pos, shown) = match is_backwards {
        true => (size - IVec3::ONE, -size),
        false => (IVec3::new(7, 1, -3), size),
    };
    let words = words.into_iter().map(|word| word as i64).collect();
    let region = compound(vec![
        ("Position", vector(pos)),
        ("Size", vector(shown)),
        (
            "BlockStatePalette",
            NbtTag::List(NbtList::Compound(states.collect())),
        ),
        ("BlockStates", NbtTag::LongArray(words)),
    ]);
    let regions = compound(vec![("house", NbtTag::Compound(region))]);
    compound(vec![("Regions", NbtTag::Compound(regions))])
}

/// @agent claude-opus-5-6
fn sponge(cells: &Cells, version: i32) -> NbtCompound {
    let (size, palette, indices) = grid(cells);
    let names: Vec<String> = palette
        .iter()
        .map(|state| format!("minecraft:{}", text_at(*state).replace("[]", "")))
        .collect();
    let names = names.iter().enumerate();
    let names = names.map(|(index, name)| (name.as_str(), NbtTag::Int(index as i32)));
    let names = NbtTag::Compound(compound(names.collect()));
    let data = NbtTag::ByteArray(indices.iter().map(|index| *index as u8).collect());
    let mut root = vec![
        ("Version", NbtTag::Int(version)),
        ("Width", NbtTag::Short(size.x as i16)),
        ("Height", NbtTag::Short(size.y as i16)),
        ("Length", NbtTag::Short(size.z as i16)),
    ];
    if version == 2 {
        root.extend([("Palette", names), ("BlockData", data)]);
        return compound(root);
    }
    let blocks = compound(vec![("Palette", names), ("Data", data)]);
    root.push(("Blocks", NbtTag::Compound(blocks)));
    compound(vec![("Schematic", NbtTag::Compound(compound(root)))])
}

/// @agent claude-opus-5-6
fn bytes(root: NbtCompound) -> Vec<u8> {
    let mut nbt = Vec::new();
    BaseNbt::new("", root).write(&mut nbt);
    let mut file = GzEncoder::new(Vec::new(), Compression::fast());
    file.write_all(&nbt).expect("memory");
    file.finish().expect("memory")
}

/// @agent claude-opus-5-6
#[rstest]
#[case::litematic(litematic(&house(), false))]
#[case::litematic_of_a_backwards_region(litematic(&house(), true))]
#[case::sponge_2(sponge(&house(), 2))]
#[case::sponge_3(sponge(&house(), 3))]
fn files_hold_the_house(#[case] root: NbtCompound) {
    let mut read = Schematic::read(&bytes(root)).expect("a schematic").blocks;
    let (corner, mut house) = (IVec3::new(0, 0, 1), house());
    house.iter_mut().for_each(|(pos, _)| *pos += corner);
    for cells in [&mut read, &mut house] {
        cells.sort_by_key(|(pos, _)| pos.to_array());
    }
    assert_eq!(read, house);
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_builds_a_schematic() {
    let path = env::temp_dir().join(format!("house-{}.litematic", process::id()));
    fs::write(&path, bytes(litematic(&house(), false))).expect("a file");
    let house = Schematic::open(&path).expect("a schematic");
    fs::remove_file(&path).expect("the file");
    let report = build_places("schematic", house.at(BlockPos::ZERO).collect(), 20_000).await;
    assert!(report.wrong.is_empty(), "{:?}", report.wrong);
    assert!(report.strays.is_empty(), "{:?}", report.strays);
}

/// @agent claude-opus-5-6
#[test]
fn other_files_are_refused() {
    let empty = Schematic::read(&bytes(NbtCompound::new()));
    assert!(matches!(empty, Err(SchematicError::Missing("Width"))));
    assert!(matches!(
        Schematic::read(b"text"),
        Err(SchematicError::Nbt(_))
    ));
}
