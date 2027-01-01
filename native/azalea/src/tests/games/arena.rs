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

use super::super::server::{Console, CorrectionPlugin, HastePlugin, Server, bot_name, join};
use crate::AgentPlugins;
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::swarm::DefaultSwarmPlugins;
use fastrand::Rng;
use minecraft_agent::math::DVec3;
use minecraft_agent::skills::games::{Event, GameMode, Host, Meaning, Outcome, Place, Signs};
use minecraft_agent::skills::{Personality, SkillLevel};
use parking_lot::Mutex;
use std::collections::BTreeMap;
use std::env;
use std::iter;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Barrier;
use tokio::time::sleep;

pub const ROUNDS: usize = 10;

/// @agent claude-opus-5-6
pub trait Arena: Send + Sync + 'static {
    fn prepare(&self, round: usize, random: &mut Rng) -> Vec<String>;

    fn kit(&self, _round: usize) -> Vec<String> {
        Vec::new()
    }

    fn start(&self) -> Vec<String> {
        Vec::new()
    }

    fn later(&self, _seconds: u32) -> Vec<String> {
        Vec::new()
    }

    fn place_of(&self, bot: usize, round: usize) -> usize;
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Death {
    pub bot: usize,
    pub cause: &'static str,
    pub seconds: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Played {
    pub seconds: u32,
    pub winner: Option<usize>,
    pub place: Option<usize>,
    pub deaths: Vec<Death>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Seat {
    pub outcome: Outcome,
    pub still: f64,
    pub still_in: &'static str,
    pub was_knocked: bool,
}

/// @agent claude-opus-5-6
pub struct Series {
    pub rounds: Vec<Played>,
    pub seats: Vec<Vec<Seat>>,
    pub complaints: Vec<String>,
}

/// @agent claude-opus-5-6
fn death(line: &str, count: usize) -> Option<(usize, &'static str)> {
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

/// @agent claude-opus-5-6
struct Umpire<A> {
    arena: Arc<A>,
    console: Console,
    count: usize,
    rate: u32,
    limit: u32,
}

impl<A: Arena> Umpire<A> {
    fn run(&self, commands: impl IntoIterator<Item = String>) {
        for command in commands {
            self.console.run(&command);
        }
    }

    async fn wait(&self, ticks: u32) {
        sleep(Duration::from_secs_f64(
            f64::from(ticks) / f64::from(self.rate),
        ))
        .await;
    }

    fn title(&self, text: &str) {
        self.console.run(&format!("title @a title \"{text}\""));
    }

    async fn round(&self, round: usize, random: &mut Rng) -> Played {
        self.run(self.arena.prepare(round, random));
        for command in [
            "gamemode survival @a",
            "clear @a",
            "effect clear @a",
            "effect give @a minecraft:instant_health 1 10 true",
            "effect give @a minecraft:saturation 1 20 true",
        ] {
            self.console.run(command);
        }
        self.run(self.arena.kit(round));
        self.wait(60).await;
        for number in ["3", "2", "1"] {
            self.title(number);
            self.wait(20).await;
        }
        self.title("Fight!");
        let first = self.console.lines().len();
        self.run(self.arena.start());
        let (mut played, mut read) = (Played::default(), first);
        while played.seconds < self.limit {
            for _ in 0..4 {
                self.wait(5).await;
                let lines = self.console.lines();
                for (bot, cause) in lines[read..]
                    .iter()
                    .filter_map(|line| death(line, self.count))
                {
                    if played.deaths.iter().all(|death| death.bot != bot) {
                        played.deaths.push(Death {
                            bot,
                            cause,
                            seconds: played.seconds,
                        });
                        self.run([format!("gamemode spectator {}", bot_name(bot))]);
                    }
                }
                read = lines.len();
                if played.deaths.len() + 1 >= self.count {
                    let is_alive = |bot: &usize| played.deaths.iter().all(|d| d.bot != *bot);
                    played.winner = (0..self.count).find(is_alive);
                    played.place = played.winner.map(|bot| self.arena.place_of(bot, round));
                    match played.winner {
                        Some(bot) => self.title(&format!("{} wins", bot_name(bot))),
                        None => self.title("Draw"),
                    }
                    return played;
                }
            }
            played.seconds += 1;
            self.run(self.arena.later(played.seconds));
        }
        self.title("Draw");
        played
    }
}

/// @agent claude-opus-5-6
pub fn signs() -> Signs {
    Signs::new([
        (Meaning::Countdown, Place::Title, "{}"),
        (Meaning::Started, Place::Title, "Fight!"),
        (Meaning::Doom, Place::Title, "Sudden death"),
        (Meaning::Won, Place::Title, "{me} wins"),
        (Meaning::Lost, Place::Title, "{} wins"),
        (Meaning::Draw, Place::Title, "Draw"),
        (Meaning::Refilled, Place::Chat, "The chests are full again"),
    ])
}

const IDLE: [&str; 4] = ["Waiting", "Countdown", "Out", "Ended"];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
struct Moves {
    still: u64,
    still_in: &'static str,
    hurt_at: u64,
    grounded_at: u64,
    is_out: bool,
}

/// @agent claude-opus-5-6
async fn watch(bot: &Client, phase: &Mutex<&'static str>, moves: &Mutex<Moves>) {
    let agent = bot.agent();
    let (mut anchor, mut since) = (DVec3::ZERO, agent.ticks());
    loop {
        bot.wait_ticks(1).await;
        let (player, now) = (agent.player(), agent.ticks());
        if player.pos.distance(anchor) > 1.0 || IDLE.contains(&*phase.lock()) {
            (anchor, since) = (player.pos, now);
        }
        let mut moves = moves.lock();
        if now - since > moves.still {
            (moves.still, moves.still_in) = (now - since, *phase.lock());
        }
        moves.is_out |= !agent.is_alive();
        if moves.is_out {
            continue;
        }
        if agent.read(|body| body.vitals().hurt_time > 0) {
            moves.hurt_at = now;
        }
        if player.on_ground {
            moves.grounded_at = now;
        }
    }
}

/// @agent claude-opus-5-6
async fn sit<M: GameMode>(
    bot: Client,
    index: usize,
    barrier: Arc<Barrier>,
    mode: impl Fn(usize) -> M,
) -> Vec<Seat> {
    let agent = bot.agent();
    let mut random = Rng::with_seed(index as u64 + 1);
    bot.with_fight(|fight| {
        fight.skill_level = SkillLevel::HARD;
        fight.personality = Personality::roll(&mut random);
        println!("{} {:?}", bot_name(index), fight.personality);
    });
    let mut seats = Vec::new();
    for round in 0..rounds() {
        while !agent.is_alive() {
            bot.wait_ticks(10).await;
        }
        barrier.wait().await;
        let phase = Arc::new(Mutex::new(IDLE[0]));
        let (shown, clock) = (Arc::clone(&phase), agent.clone());
        let host = Host::new(signs()).seed((round * 10 + index) as u64);
        let host = host.listen(move |event| {
            if let Event::Phase(phase) = event {
                *shown.lock() = *phase;
            }
            let name = bot_name(index);
            println!("round {round} {:>6} {name} {event:?}", clock.ticks());
        });
        let moves = Mutex::new(Moves::default());
        let outcome = tokio::select! {
            outcome = bot.play(mode(round), host) => outcome,
            () = watch(&bot, &phase, &moves) => None,
        };
        for step in agent.take_steps() {
            println!("round {round} {} step {step}", bot_name(index));
        }
        let moves = moves.into_inner();
        seats.push(Seat {
            outcome: outcome.unwrap_or(Outcome::Draw),
            still: moves.still as f64 / 20.0,
            still_in: moves.still_in,
            was_knocked: moves.hurt_at + 20 >= moves.grounded_at,
        });
    }
    seats
}

/// @agent claude-opus-5-6
pub fn rounds() -> usize {
    env::var("ROUNDS").map_or(ROUNDS, |rounds| rounds.parse().expect("a number"))
}

/// @agent claude-opus-5-6
pub async fn series<M: GameMode>(
    server: &Server,
    count: usize,
    limit: u32,
    arena: impl Arena,
    mode: impl Fn(usize) -> M + Clone + Send + Sync + 'static,
) -> Series {
    let haste = HastePlugin::from_env();
    let umpire = Umpire {
        arena: Arc::new(arena),
        console: server.console.clone(),
        count,
        rate: haste.rate,
        limit,
    };
    server.console.run(&format!("tick rate {}", haste.rate));
    let barrier = Arc::new(Barrier::new(count + 1));
    let gate = Arc::clone(&barrier);
    let umpire = tokio::spawn(async move {
        let mut random = Rng::with_seed(7);
        let mut played = Vec::new();
        for round in 0..rounds() {
            gate.wait().await;
            let result = umpire.round(round, &mut random).await;
            println!("round {round}: {result:?}");
            played.push(result);
        }
        played
    });
    let work = move |bot: Client, index: usize| {
        let (barrier, mode) = (Arc::clone(&barrier), mode.clone());
        Box::pin(sit(bot, index, barrier, mode)) as _
    };
    let total = (f64::from(limit) + 15.0) * rounds() as f64 * 20.0;
    let limit = Duration::from_secs_f64(total / f64::from(server_rate()) + 30.0);
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin, haste);
    let seats: Vec<Vec<Seat>> = join(server, count, plugins, limit, Arc::new(work)).await;
    let complaints = server.console.complaints_after("joined the game");
    let complaints = complaints
        .into_iter()
        .filter(|line| !line.contains("System chat"));
    let mut rounds = umpire.await.expect("the umpire sees the rounds through");
    for (round, played) in rounds.iter_mut().enumerate() {
        for death in &mut played.deaths {
            if death.cause == "void" && seats[death.bot][round].was_knocked {
                death.cause = "knocked into the void";
            }
        }
    }
    Series {
        rounds,
        seats,
        complaints: complaints.collect(),
    }
}

/// @agent claude-opus-5-6
fn server_rate() -> u32 {
    HastePlugin::from_env().rate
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
                } = death;
                format!("{} {cause} at {seconds} s", bot_name(*bot))
            });
            let deaths: Vec<String> = deaths.collect();
            let winner = played.winner.map_or_else(|| "-".into(), bot_name);
            let place = played.place.map_or(0, |place| place + 1);
            let seats = self.seats.iter().map(|seats| seats[round]);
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
        println!("causes {causes:?}, wins per start {wins:?}, longest still {still} s");
    }

    pub fn check(&self) {
        assert!(self.complaints.is_empty(), "{:#?}", self.complaints);
        for (round, played) in self.rounds.iter().enumerate() {
            let winner = played.winner.expect("every round has a winner");
            for (bot, seats) in self.seats.iter().enumerate() {
                let won = seats[round].outcome == Outcome::Won;
                assert_eq!(won, bot == winner, "round {round}, {}", bot_name(bot));
                assert!(
                    seats[round].still <= 20.0,
                    "round {round}, {}",
                    bot_name(bot)
                );
            }
        }
    }
}

/// @agent claude-opus-5-6
pub fn give(bot: usize, kit: &[&str]) -> Vec<String> {
    let give = |item: &&str| format!("item replace entity {} {item}", bot_name(bot));
    iter::once(format!("clear {}", bot_name(bot)))
        .chain(kit.iter().map(give))
        .collect()
}
