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

mod islands;

use super::super::server::{Server, bot_name};
use super::arena::{Judge, count_down, rounds, series, wait};
use super::series::{Death, Played, Series, death};
use fastrand::Rng;
use islands::{COLORS, FLOOR, Islands, catalogue};
use minecraft_agent::skills::games::bedwars::{BedWars, Match, Team};
use std::iter;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Life {
    is_out: bool,
    back_at: Option<u32>,
}

/// @agent claude-opus-5-6
fn bought(line: &str) -> Option<(usize, usize)> {
    let (name, token) = line.split_once("] bought ")?;
    let (_, name) = name.rsplit_once('[')?;
    let bot = name.strip_prefix("bot")?.parse().ok()?;
    let tokens = ["paper", "book", "brick"];
    let token = tokens.iter().position(|other| *other == token.trim())?;
    Some((bot, token))
}

impl Judge for Islands {
    async fn round(&self, round: usize, _: &mut Rng) -> Played {
        let count = self.teams * self.size;
        self.run(self.prepare(round));
        wait(60).await;
        count_down(&self.console).await;
        let mut played = Played::default();
        let mut beds = vec![true; self.teams];
        let mut tiers = vec![[0; 3]; self.teams];
        let mut lives = vec![
            Life {
                is_out: false,
                back_at: None,
            };
            count
        ];
        let mut read = self.console.lines().len();
        for step in 0..4 * 1200 {
            played.seconds = step / 4;
            if step % 4 == 0 {
                let forges: Vec<u32> = tiers.iter().map(|tiers| tiers[2]).collect();
                self.run(self.generate(played.seconds, round, &forges));
                self.run(self.enhance(&tiers));
                if played.seconds == 720 {
                    for team in 0..self.teams {
                        let ((x, z), y) = (self.bed(team, round), FLOOR + 1);
                        self.run([format!("setblock {x} {y} {z} air")]);
                    }
                }
            }
            self.run(self.watch(&beds, round));
            wait(5).await;
            let lines = self.console.lines();
            for line in &lines[read..] {
                let gone = (0..self.teams).find(|team| {
                    beds[*team] && line.contains(&format!("{} bed is gone", COLORS[*team]))
                });
                if let Some(team) = gone {
                    beds[team] = false;
                    played.beds.push((team, played.seconds));
                    let color = COLORS[team];
                    self.run([format!(
                        "scoreboard players display name {color} beds \"{color} bed is lost\""
                    )]);
                }
                if let Some((bot, token)) = bought(line) {
                    tiers[bot / self.size][token] += 1;
                    let item = ["paper", "book", "brick"][token];
                    self.run([format!("clear {} {item}", bot_name(bot))]);
                }
                let Some((bot, cause)) = death(line, count) else {
                    continue;
                };
                if lives[bot].is_out || lives[bot].back_at.is_some() {
                    continue;
                }
                let is_final = !beds[bot / self.size];
                played.deaths.push(Death {
                    bot,
                    cause,
                    seconds: played.seconds,
                    is_final,
                });
                lives[bot] = Life {
                    is_out: is_final,
                    back_at: (!is_final).then_some(step + 20),
                };
                self.run([format!("gamemode spectator {}", bot_name(bot))]);
            }
            read = lines.len();
            for (bot, life) in lives.iter_mut().enumerate() {
                if life.back_at.is_some_and(|at| step >= at) {
                    life.back_at = None;
                    self.run(self.return_home(bot, round));
                }
            }
            let standing = |team: &usize| self.members(*team).any(|bot| !lives[bot].is_out);
            let left: Vec<usize> = (0..self.teams).filter(standing).collect();
            if left.len() < 2 {
                played.winners = left.iter().flat_map(|team| self.members(*team)).collect();
                played.place = left.first().map(|team| self.island(*team, round));
                break;
            }
        }
        played.blocks = self.count_blocks(count).await;
        match played.winners.first() {
            Some(bot) => {
                let color = COLORS[bot / self.size];
                self.console
                    .run(&format!("title @a[team={color}] title \"Victory\""));
                self.console
                    .run(&format!("title @a[team=!{color}] title \"Defeat\""));
            }
            None => self.console.run("title @a title \"Draw\""),
        }
        played
    }
}

impl Islands {
    async fn count_blocks(&self, count: usize) -> u32 {
        let read = self.console.lines().len();
        for bot in 0..count {
            for kind in ["wool", "planks", "stone"] {
                let name = bot_name(bot);
                self.run([format!("scoreboard players get {name} {kind}")]);
            }
        }
        wait(10).await;
        let lines = self.console.lines();
        let counts = lines[read..].iter().filter_map(|line| {
            let (_, count) = line.split_once(" has ")?;
            count.split_once(" [")?.0.parse::<u32>().ok()
        });
        counts.sum()
    }
}

/// @agent claude-opus-5-6
fn show(series: &Series, name: &str, size: usize) {
    println!(
        "| {name} | length | winner | island | beds broken | deaths (final) | blocks | longest still |"
    );
    println!("|---|---|---|---|---|---|---|---|");
    for (round, played) in series.rounds.iter().enumerate() {
        let beds = played.beds.iter();
        let beds = beds.map(|(team, seconds)| format!("{} {seconds} s", COLORS[*team]));
        let beds: Vec<String> = beds.collect();
        let finals = played.deaths.iter().filter(|death| death.is_final).count();
        let seats = series.seats.iter().map(|seats| &seats[round]);
        let stillest = seats.max_by(|one, other| one.still.total_cmp(&other.still));
        let stillest = stillest.expect("bots play");
        let winner = played.winners.first();
        println!(
            "| {} | {} s | {} {} | {} | {} | {} ({finals}) | {} | {} s, {} |",
            round + 1,
            played.seconds,
            winner.map_or("-", |bot| COLORS[bot / size]),
            played.names(),
            played.place.map_or(0, |place| place + 1),
            beds.join(", "),
            played.deaths.len(),
            played.blocks,
            stillest.still,
            stillest.still_in,
        );
    }
    series.sum_up(4);
}

/// @agent claude-opus-5-6
async fn play(name: &str, teams: usize, size: usize) {
    let server = Server::start_in_void(name);
    for command in [
        "forceload add -48 -48 47 47",
        "gamerule immediate_respawn true",
        "gamerule fall_damage true",
        "gamerule keep_inventory true",
        "difficulty normal",
        "fill -3 30 -3 3 30 3 barrier",
        "setworldspawn 0 31 0",
        "scoreboard objectives add beds dummy \"Bed Wars\"",
        "scoreboard objectives setdisplay sidebar beds",
        "scoreboard objectives add wool minecraft.used:minecraft.white_wool",
        "scoreboard objectives add planks minecraft.used:minecraft.oak_planks",
        "scoreboard objectives add stone minecraft.used:minecraft.end_stone",
    ] {
        server.console.run(command);
    }
    for color in COLORS {
        for command in [
            format!("team add {color}"),
            format!("team modify {color} color {color}"),
            format!("team modify {color} friendlyFire false"),
        ] {
            server.console.run(&command);
        }
    }
    let matches: Vec<Match> = iter::repeat_with(Match::default).take(rounds()).collect();
    let mode = move |round: usize| {
        let all = COLORS.iter().take(teams);
        let all = all.map(|color| Team::new(color, color, &format!("{color} bed is lost")));
        let mut mode = BedWars::new(all.collect(), catalogue(), matches[round].clone());
        mode.upgrader = "wandering_trader".into();
        mode
    };
    let islands = Islands {
        console: server.console.clone(),
        teams,
        size,
    };
    let series = series(&server, teams * size, 1200, islands, mode).await;
    show(&series, name, size);
    assert_eq!(series.rounds.len(), rounds());
    series.check();
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn four_bots_play_bed_wars() {
    play("bedwars", 4, 1).await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn two_teams_play_bed_wars() {
    play("bedwars2", 2, 2).await;
}
