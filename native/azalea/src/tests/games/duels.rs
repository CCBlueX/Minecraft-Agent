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

use super::super::server::{GROUND, Server, bot_name};
use super::arena::{Arena, Umpire, give, rounds, series};
use fastrand::Rng;
use minecraft_agent::skills::games::Duels;

const KITS: [&[&str]; 2] = [
    &[
        "hotbar.0 with iron_sword",
        "hotbar.1 with fishing_rod",
        "hotbar.2 with bow",
        "hotbar.3 with arrow 8",
        "armor.head with iron_helmet",
        "armor.chest with iron_chestplate",
        "armor.legs with iron_leggings",
        "armor.feet with iron_boots",
    ],
    &[
        "hotbar.0 with diamond_axe",
        "hotbar.1 with diamond_sword",
        "hotbar.2 with golden_apple 2",
        "weapon.offhand with shield",
        "armor.head with iron_helmet",
        "armor.chest with iron_chestplate",
        "armor.legs with iron_leggings",
        "armor.feet with iron_boots",
    ],
];

/// @agent claude-opus-5-6
struct Ring;

impl Arena for Ring {
    fn prepare(&self, round: usize, _: &mut Rng) -> Vec<String> {
        let mut commands = vec!["kill @e[type=!player]".to_owned()];
        for bot in 0..2 {
            let (x, y_rot) = [(-10, -90), (10, 90)][self.place_of(bot, round)];
            commands.push(format!("tp {} {x}.5 {GROUND} 0.5 {y_rot} 0", bot_name(bot)));
        }
        commands
    }

    fn place_of(&self, bot: usize, round: usize) -> usize {
        (bot + round) % 2
    }

    fn kit(&self, round: usize) -> Vec<String> {
        (0..2).flat_map(|bot| give(bot, KITS[round % 2])).collect()
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn two_bots_play_duels() {
    let server = Server::start("duels");
    for command in [
        "forceload add -32 -32 31 31",
        "gamerule immediate_respawn true",
        "difficulty normal",
        "setworldspawn 0 -60 20",
    ] {
        server.console.run(command);
    }
    for (x, z, far_x, far_z) in [
        (-16, -16, 16, -16),
        (-16, 16, 16, 16),
        (-16, -16, -16, 16),
        (16, -16, 16, 16),
    ] {
        let (low, high) = (GROUND, GROUND + 4);
        let fill = format!("fill {x} {low} {z} {far_x} {high} {far_z} barrier");
        server.console.run(&fill);
    }
    let umpire = Umpire::new(&server, 2, 180, Ring);
    let series = series(&server, 2, 180, umpire, |_| Duels::default()).await;
    series.show("duel", 2);
    assert_eq!(series.rounds.len(), rounds());
    series.check();
}
