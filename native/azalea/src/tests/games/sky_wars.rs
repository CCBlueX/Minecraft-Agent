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

use super::super::server::{Server, bot_name};
use super::arena::{Arena, rounds, series};
use fastrand::Rng;
use minecraft_agent::skills::games::skywars::SkyWars;

const FLOOR: i32 = -30;
const FAR: i32 = 22;
const STARTS: [(i32, i32); 4] = [(-FAR, 0), (FAR, 0), (0, -FAR), (0, FAR)];
const LOOT: [(&str, u32); 22] = [
    ("iron_sword", 1),
    ("stone_sword", 1),
    ("stone_axe", 1),
    ("iron_helmet", 1),
    ("iron_chestplate", 1),
    ("iron_leggings", 1),
    ("iron_boots", 1),
    ("leather_chestplate", 1),
    ("chainmail_leggings", 1),
    ("bow", 1),
    ("arrow", 12),
    ("cobblestone", 32),
    ("oak_planks", 32),
    ("cobblestone", 48),
    ("golden_apple", 1),
    ("cooked_beef", 6),
    ("bread", 5),
    ("ender_pearl", 1),
    ("snowball", 8),
    ("egg", 8),
    ("fishing_rod", 1),
    ("shield", 1),
];

/// @agent claude-opus-5-6
struct Islands;

/// @agent claude-opus-5-6
fn chest(x: i32, z: i32, items: &[(&str, u32)], random: &mut Rng) -> String {
    let mut slots: Vec<u32> = (0..27).collect();
    random.shuffle(&mut slots);
    let items = items.iter().zip(slots);
    let items = items.map(|((name, count), slot)| {
        format!("{{Slot:{slot}b,id:\"minecraft:{name}\",count:{count}}}")
    });
    let items: Vec<String> = items.collect();
    let y = FLOOR + 1;
    format!("setblock {x} {y} {z} chest{{Items:[{}]}}", items.join(","))
}

/// @agent claude-opus-5-6
fn some(count: usize, random: &mut Rng) -> Vec<(&'static str, u32)> {
    random.choose_multiple(LOOT, count)
}

/// @agent claude-opus-5-6
fn middle(random: &mut Rng) -> Vec<String> {
    let rare = [
        ("diamond_sword", 1),
        ("diamond_chestplate", 1),
        ("diamond_leggings", 1),
        ("ender_pearl", 2),
        ("golden_apple", 2),
    ];
    let chests = [(-3, -3), (3, -3), (-3, 3), (3, 3)];
    let chests = chests.iter().map(|(x, z)| {
        let mut items = some(5, random);
        items.extend(random.choose_multiple(rare, 2));
        chest(*x, *z, &items, random)
    });
    chests.collect()
}

impl Arena for Islands {
    fn prepare(&self, round: usize, random: &mut Rng) -> Vec<String> {
        let mut commands = vec!["kill @e[type=!player]".to_owned()];
        for low in (FLOOR - 12..FLOOR + 24).step_by(4) {
            let high = low + 3;
            commands.push(format!("fill -40 {low} -40 40 {high} 40 air"));
        }
        for (radius, x, z) in STARTS.iter().map(|(x, z)| (4, *x, *z)).chain([(6, 0, 0)]) {
            for (block, depth) in [("stone", 3), ("dirt", 2), ("grass_block", 0)] {
                let (west, north, east, south) = (x - radius, z - radius, x + radius, z + radius);
                let (low, high) = (FLOOR - depth, FLOOR - depth / 2);
                commands.push(format!(
                    "fill {west} {low} {north} {east} {high} {south} {block}"
                ));
            }
        }
        for (x, z) in STARTS {
            let kits = [
                [("stone_sword", 1), ("cobblestone", 48)],
                [("iron_chestplate", 1), ("white_wool", 32)],
                [("iron_boots", 1), ("bread", 4)],
            ];
            for (kit, (side_x, side_z)) in kits.iter().zip([(-3, -3), (3, -3), (-3, 3)]) {
                let mut items = kit.to_vec();
                items.extend(some(3, random));
                commands.push(chest(x + side_x, z + side_z, &items, random));
            }
            let (low, high) = (FLOOR + 3, FLOOR + 7);
            commands.push(format!(
                "fill {} {low} {} {} {high} {} glass hollow",
                x - 1,
                z - 1,
                x + 1,
                z + 1
            ));
        }
        commands.extend(middle(random));
        for bot in 0..4 {
            let (x, z) = STARTS[self.place_of(bot, round)];
            let y = FLOOR + 4;
            commands.push(format!("tp {} {x}.5 {y} {z}.5", bot_name(bot)));
        }
        commands
    }

    fn start(&self) -> Vec<String> {
        let cages = STARTS.iter().map(|(x, z)| {
            let (low, high) = (FLOOR + 3, FLOOR + 7);
            format!(
                "fill {} {low} {} {} {high} {} air",
                x - 1,
                z - 1,
                x + 1,
                z + 1
            )
        });
        cages.collect()
    }

    fn later(&self, seconds: u32) -> Vec<String> {
        match seconds {
            150 => {
                let mut commands = middle(&mut Rng::with_seed(11));
                commands.push("tellraw @a \"The chests are full again\"".into());
                commands
            }
            240 => vec!["title @a title \"Sudden death\"".into()],
            _ => Vec::new(),
        }
    }

    fn place_of(&self, bot: usize, round: usize) -> usize {
        (bot + round) % 4
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn four_bots_play_sky_wars() {
    let server = Server::start_in_void("skywars");
    for command in [
        "forceload add -48 -48 47 47",
        "gamerule immediate_respawn true",
        "gamerule fall_damage true",
        "gamerule keep_inventory false",
        "difficulty normal",
        "fill -3 30 -3 3 30 3 barrier",
        "setworldspawn 0 31 0",
    ] {
        server.console.run(command);
    }
    let series = series(&server, 4, 420, Islands, |_| SkyWars::default()).await;
    series.show("sky wars", 4);
    assert_eq!(series.rounds.len(), rounds());
    series.check();
}
