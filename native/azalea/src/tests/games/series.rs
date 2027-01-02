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

use super::super::server::bot_name;
use minecraft_agent::skills::games::Outcome;
use std::collections::BTreeMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Death {
    pub bot: usize,
    pub cause: &'static str,
    pub seconds: u32,
    pub is_final: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Played {
    pub seconds: u32,
    pub winners: Vec<usize>,
    pub place: Option<usize>,
    pub deaths: Vec<Death>,
    pub beds: Vec<(usize, u32)>,
    pub blocks: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Seat {
    pub outcome: Outcome,
    pub still: f64,
    pub still_in: &'static str,
    pub idle: f64,
    pub knocks: Vec<bool>,
}

/// @agent claude-opus-5-6
pub struct Series {
    pub rounds: Vec<Played>,
    pub seats: Vec<Vec<Seat>>,
    pub complaints: Vec<String>,
}

/// @agent claude-opus-5-6
pub fn death(line: &str, count: usize) -> Option<(usize, &'static str)> {
    let (_, text) = line.split_once("System chat: ")?;
    let (name, rest) = text.split_once(' ')?;
    let bot = (0..count).find(|index| bot_name(*index) == name)?;
    let causes = [
        ("fell out of the world", "void"),
        (
            "didn't want to live in the same world",
            "knocked into the void",
        ),
        ("was slain by", "sword"),
        ("was shot by", "bow"),
        ("hit the ground too hard", "fall"),
        ("fell from a high place", "fall"),
        ("was doomed to fall", "fall"),
        ("burned to death", "fire"),
        ("blew up", "blast"),
        ("was blown up", "blast"),
        ("died", "other"),
        ("was killed", "other"),
        ("was pummeled by", "thrown item"),
        ("suffocated", "suffocated"),
    ];
    let found = causes.iter().find(|(text, _)| rest.starts_with(text))?;
    Some((bot, found.1))
}

impl Played {
    /// @agent claude-opus-5-6
    pub fn names(&self) -> String {
        let names = self.winners.iter().map(|bot| bot_name(*bot));
        names.collect::<Vec<_>>().join(" ")
    }
}

impl Series {
    pub fn show(&self, name: &str, places: usize) {
        println!(
            "| {name} | length | winner | start | longest still | deaths |\n|---|---|---|---|---|---|"
        );
        for (round, played) in self.rounds.iter().enumerate() {
            let deaths = played.deaths.iter().map(|death| {
                let Death {
                    bot,
                    cause,
                    seconds,
                    ..
                } = death;
                format!("{} {cause} at {seconds} s", bot_name(*bot))
            });
            let deaths: Vec<String> = deaths.collect();
            let winner = played.names();
            let place = played.place.map_or(0, |place| place + 1);
            let seats = self.seats.iter().map(|seats| &seats[round]);
            let stillest = seats.max_by(|one, other| one.still.total_cmp(&other.still));
            let Seat {
                still, still_in, ..
            } = stillest.expect("bots play");
            let (length, deaths) = (played.seconds, deaths.join(", "));
            println!(
                "| {} | {length} s | {winner} | {place} | {still} s, {still_in} | {deaths} |",
                round + 1
            );
        }
        self.sum_up(places);
    }

    /// @agent claude-opus-5-6
    pub fn sum_up(&self, places: usize) {
        let mut causes: BTreeMap<&str, usize> = BTreeMap::new();
        for death in self.rounds.iter().flat_map(|played| &played.deaths) {
            *causes.entry(death.cause).or_default() += 1;
        }
        let wins = (0..places).map(|place| {
            let rounds = self.rounds.iter();
            rounds.filter(|played| played.place == Some(place)).count()
        });
        let wins: Vec<usize> = wins.collect();
        let still = self.seats.iter().flatten().map(|seat| seat.still);
        let still = still.fold(0.0, f64::max);
        let idle = self.seats.iter().flatten().map(|seat| seat.idle);
        let idle = idle.fold(0.0, f64::max);
        println!(
            "causes {causes:?}, wins per start {wins:?}, longest still {still} s, \
             with nothing coming in {idle} s"
        );
    }

    pub fn check(&self) {
        assert!(self.complaints.is_empty(), "{:#?}", self.complaints);
        for (round, played) in self.rounds.iter().enumerate() {
            assert!(!played.winners.is_empty(), "round {round} has no winner");
            for (bot, seats) in self.seats.iter().enumerate() {
                let won = seats[round].outcome == Outcome::Won;
                assert_eq!(
                    won,
                    played.winners.contains(&bot),
                    "round {round}, {}",
                    bot_name(bot)
                );
                assert!(
                    seats[round].idle <= 20.0,
                    "round {round}, {}",
                    bot_name(bot)
                );
            }
        }
    }
}
