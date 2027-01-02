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
use super::arena::{Arena, Umpire, clear, rounds, series};
use super::loot::{RARE, chest, some};
use fastrand::Rng;
use minecraft_agent::skills::games::blitz::Blitz;
use std::f64::consts::TAU;

const FLOOR: i32 = -30;
const COUNT: usize = 6;
const REFILL: u32 = 120;
const DEATHMATCH: u32 = 210;

/// @agent claude-opus-5-6
struct Field;

/// @agent claude-opus-5-6
fn around(index: usize, count: usize, radius: f64) -> (i32, i32) {
    let (z, x) = (index as f64 * TAU / count as f64).sin_cos();
    ((x * radius).round() as i32, (z * radius).round() as i32)
}

/// @agent claude-opus-5-6
fn chests(random: &mut Rng) -> Vec<String> {
    let mut commands = Vec::new();
    for index in 0..6 {
        let (x, z) = around(index, 6, 3.0);
        let mut items = some(6, random);
        items.extend(random.choose_multiple(RARE, 1));
        commands.push(chest((x, FLOOR + 1, z), &items, random));
    }
    for index in 0..12 {
        let (x, z) = around(index, 12, 26.0);
        commands.push(chest((x + 2, FLOOR + 1, z + 2), &some(4, random), random));
    }
    commands
}

impl Arena for Field {
    fn prepare(&self, round: usize, random: &mut Rng) -> Vec<String> {
        let mut commands = vec!["kill @e[type=!player]".to_owned()];
        commands.extend(clear(FLOOR));
        let (ground, wall) = (FLOOR - 2, FLOOR + 4);
        commands.push(format!("fill -36 {ground} -36 36 {FLOOR} 36 grass_block"));
        for side in ["-36 {} -36 36 {} -36", "-36 {} 36 36 {} 36"] {
            let side = side.replacen("{}", &FLOOR.to_string(), 1);
            let side = side.replacen("{}", &wall.to_string(), 1);
            commands.push(format!("fill {side} stone_bricks"));
        }
        for x in [-36, 36] {
            commands.push(format!("fill {x} {FLOOR} -36 {x} {wall} 36 stone_bricks"));
        }
        for _ in 0..14 {
            let (x, z) = (random.i32(-30..=28), random.i32(-30..=28));
            if x.abs() > 18 || z.abs() > 18 {
                let (low, high) = (FLOOR + 1, FLOOR + random.i32(1..=3));
                let (east, south) = (x + random.i32(0..=3), z + random.i32(0..=3));
                commands.push(format!("fill {x} {low} {z} {east} {high} {south} stone"));
            }
        }
        commands.extend(chests(random));
        for bot in 0..COUNT {
            let (x, z) = around(self.place_of(bot, round), COUNT, 14.0);
            let (low, y, high) = (FLOOR + 1, FLOOR + 2, FLOOR + 5);
            let (west, north, east, south) = (x - 1, z - 1, x + 1, z + 1);
            commands.push(format!(
                "fill {west} {low} {north} {east} {high} {south} barrier hollow"
            ));
            commands.push(format!("tp {} {x}.5 {y} {z}.5", bot_name(bot)));
        }
        commands
    }

    fn start(&self) -> Vec<String> {
        let all = (0..COUNT).map(|place| around(place, COUNT, 14.0));
        let cages = all.map(|(x, z)| {
            let (low, high) = (FLOOR + 1, FLOOR + 5);
            let (west, north, east, south) = (x - 1, z - 1, x + 1, z + 1);
            format!("fill {west} {low} {north} {east} {high} {south} air")
        });
        cages.collect()
    }

    fn later(&self, seconds: u32) -> Vec<String> {
        let clock = |name: &str, until: u32| {
            let left = until.saturating_sub(seconds);
            let text = format!("{name} in {}:{:02}", left / 60, left % 60);
            format!("scoreboard players display name {name} clock \"{text}\"")
        };
        let mut commands = vec![clock("Refill", REFILL), clock("Deathmatch", DEATHMATCH)];
        if seconds == REFILL {
            commands.extend(chests(&mut Rng::with_seed(12)));
            commands.push("tellraw @a \"The chests are full again\"".into());
        }
        if seconds == DEATHMATCH {
            let y = FLOOR + 1;
            let spread = format!("spreadplayers 0 0 6 12 under {} false", y + 3);
            commands.push(format!("{spread} @a[gamemode=survival]"));
        }
        if seconds == DEATHMATCH + 10 {
            commands.push("title @a title \"Deathmatch\"".into());
        }
        commands
    }

    fn place_of(&self, bot: usize, round: usize) -> usize {
        (bot + round) % COUNT
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn six_bots_play_blitz() {
    let server = Server::start_in_void("blitz");
    for command in [
        "forceload add -48 -48 47 47",
        "gamerule immediate_respawn true",
        "gamerule fall_damage true",
        "gamerule keep_inventory false",
        "difficulty normal",
        "fill -3 30 -3 3 30 3 barrier",
        "setworldspawn 0 31 0",
        "scoreboard objectives add clock dummy \"Blitz\"",
        "scoreboard objectives setdisplay sidebar clock",
        "scoreboard players set Refill clock 2",
        "scoreboard players set Deathmatch clock 1",
    ] {
        server.console.run(command);
    }
    let umpire = Umpire::new(&server, COUNT, 420, Field);
    let series = series(&server, COUNT, 420, umpire, |_| Blitz::default()).await;
    series.show("blitz", COUNT);
    assert_eq!(series.rounds.len(), rounds());
    series.check();
}
