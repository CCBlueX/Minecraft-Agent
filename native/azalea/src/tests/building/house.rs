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

use super::places::{build_places, text_at};
use crate::blocks::palette;
use azalea::block::BlockState;
use minecraft_agent::math::BlockPos;
use minecraft_agent::skills::StateText;
use std::collections::BTreeMap;

const LAST: BlockPos = BlockPos::new(6, 6, 5);

/// @agent claude-opus-5-6
fn state(text: &str) -> BlockState {
    let (name, values) = text.split_once('[').unwrap_or((text, ""));
    let values = values.trim_end_matches(']').split(',');
    let values: Vec<(&str, &str)> = values.filter_map(|value| value.split_once('=')).collect();
    let id = palette().find(&StateText::new(name, &values));
    BlockState::try_from(u32::from(id.expect("a block"))).expect("a state")
}

/// @agent claude-opus-5-6
pub fn house() -> Vec<(BlockPos, BlockState)> {
    let mut cells = BTreeMap::new();
    let mut set = |x: i32, y: i32, z: i32, text: &str| {
        cells.insert((y, x, z), state(text));
    };
    for x in 0..=LAST.x {
        for z in 0..=LAST.z {
            set(x, 0, z, "oak_planks");
            let is_wall = x == 0 || x == LAST.x || z == 0 || z == LAST.z;
            let is_corner = (x == 0 || x == LAST.x) && (z == 0 || z == LAST.z);
            for y in 1..=3 {
                match (is_wall, is_corner) {
                    (true, true) => set(x, y, z, "oak_log[axis=y]"),
                    (true, false) if y == 2 && x % 2 == 0 && z != 0 => set(x, y, z, "glass"),
                    (true, false) => set(x, y, z, "cobblestone"),
                    _ => {}
                }
            }
        }
        for step in 0..3 {
            let y = 4 + step;
            let stairs = |facing| format!("oak_stairs[facing={facing},half=bottom,shape=straight]");
            set(x, y, step, &stairs("south"));
            set(x, y, LAST.z - step, &stairs("north"));
            let is_gable = x == 0 || x == LAST.x;
            for z in step + 1..LAST.z - step {
                if is_gable {
                    set(x, y, z, "spruce_planks");
                }
            }
        }
    }
    set(
        3,
        0,
        -1,
        "oak_stairs[facing=south,half=bottom,shape=straight]",
    );
    set(
        3,
        1,
        0,
        "oak_door[facing=south,half=lower,hinge=right,open=false]",
    );
    set(
        3,
        2,
        0,
        "oak_door[facing=south,half=upper,hinge=right,open=false]",
    );
    set(1, 2, 0, "glass");
    set(2, 3, 1, "wall_torch[facing=south]");
    set(1, 1, 4, "furnace[facing=north]");
    set(2, 1, 4, "crafting_table");
    set(5, 1, 1, "torch");
    set(1, 1, 2, "oak_slab[type=double]");
    set(4, 1, 4, "chest[facing=north,type=single]");
    let cells = cells.into_iter();
    cells
        .map(|((y, x, z), state)| (BlockPos::new(x, y, z), state))
        .collect()
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_builds_a_house() {
    let report = build_places("house", house(), 20_000).await;
    assert!(report.wrong.is_empty(), "{:?}", report.wrong);
    assert!(report.strays.is_empty(), "{:?}", report.strays);
}

/// @agent claude-opus-5-6
#[test]
fn the_house_has_a_roof_and_a_door() {
    let house = house();
    let count = |name: &str| {
        let cells = house.iter();
        cells
            .filter(|(_, state)| text_at(*state).starts_with(name))
            .count()
    };
    assert_eq!(count("oak_stairs"), 43);
    assert_eq!(count("oak_door"), 2);
    assert_eq!(count("wall_torch") + count("torch"), 2);
}
