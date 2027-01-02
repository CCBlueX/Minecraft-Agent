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
use super::series::{Death, Played, Seat, Series, death};
use crate::AgentPlugins;
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::swarm::DefaultSwarmPlugins;
use fastrand::Rng;
use minecraft_agent::math::DVec3;
use minecraft_agent::skills::games::{Event, GameMode, Host, Meaning, Outcome, Place, Signs};
use minecraft_agent::skills::{Personality, SkillLevel};
use parking_lot::Mutex;
use std::env;
use std::iter;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Barrier;
use tokio::time::sleep;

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
pub trait Judge: Send + Sync + 'static {
    fn round(&self, round: usize, random: &mut Rng) -> impl Future<Output = Played> + Send;
}

/// @agent claude-opus-5-6
pub struct Umpire<A> {
    arena: A,
    console: Console,
    count: usize,
    limit: u32,
}

impl<A> Umpire<A> {
    /// @agent claude-opus-5-6
    pub fn new(server: &Server, count: usize, limit: u32, arena: A) -> Self {
        Self {
            arena,
            console: server.console.clone(),
            count,
            limit,
        }
    }
}

impl<A: Arena> Umpire<A> {
    fn run(&self, commands: impl IntoIterator<Item = String>) {
        for command in commands {
            self.console.run(&command);
        }
    }

    fn title(&self, text: &str) {
        self.console.run(&format!("title @a title \"{text}\""));
    }
}

impl<A: Arena> Judge for Umpire<A> {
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
        wait(60).await;
        count_down(&self.console).await;
        let first = self.console.lines().len();
        self.run(self.arena.start());
        let (mut played, mut read) = (Played::default(), first);
        while played.seconds < self.limit {
            for _ in 0..4 {
                wait(5).await;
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
                            is_final: true,
                        });
                        self.run([format!("gamemode spectator {}", bot_name(bot))]);
                    }
                }
                read = lines.len();
                if played.deaths.len() + 1 >= self.count {
                    let is_alive = |bot: &usize| played.deaths.iter().all(|d| d.bot != *bot);
                    played.winners = (0..self.count).filter(is_alive).collect();
                    let winner = played.winners.first().copied();
                    played.place = winner.map(|bot| self.arena.place_of(bot, round));
                    match winner {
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
pub async fn wait(ticks: u32) {
    let seconds = f64::from(ticks) / f64::from(server_rate());
    sleep(Duration::from_secs_f64(seconds)).await;
}

/// @agent claude-opus-5-6
pub async fn count_down(console: &Console) {
    for title in ["3", "2", "1"] {
        console.run(&format!("title @a title \"{title}\""));
        wait(20).await;
    }
    console.run("title @a title \"Fight!\"");
}

/// @agent claude-opus-5-6
pub fn signs() -> Signs {
    Signs::new([
        (Meaning::Countdown, Place::Title, "{}"),
        (Meaning::Started, Place::Title, "Fight!"),
        (Meaning::Doom, Place::Title, "Sudden death"),
        (Meaning::Won, Place::Title, "{me} wins"),
        (Meaning::Lost, Place::Title, "{} wins"),
        (Meaning::Won, Place::Title, "Victory"),
        (Meaning::Lost, Place::Title, "Defeat"),
        (Meaning::Draw, Place::Title, "Draw"),
        (Meaning::Refilled, Place::Chat, "The chests are full again"),
        (Meaning::RefillsIn, Place::Sidebar, "Refill in {}"),
        (Meaning::DeathmatchIn, Place::Sidebar, "Deathmatch in {}"),
        (Meaning::Deathmatch, Place::Title, "Deathmatch"),
    ])
}

const IDLE: [&str; 4] = ["Waiting", "Countdown", "Out", "Ended"];

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
struct Moves {
    still: u64,
    still_in: &'static str,
    idle: u64,
    hurt_at: u64,
    grounded_at: u64,
    is_out: bool,
    knocks: Vec<bool>,
}

/// @agent claude-opus-5-6
async fn watch(bot: &Client, phase: &Mutex<&'static str>, moves: &Mutex<Moves>) {
    let agent = bot.agent();
    let (mut anchor, mut since) = (DVec3::ZERO, agent.ticks());
    let (mut pack, mut idle_since) = (0, since);
    loop {
        bot.wait_ticks(1).await;
        let (player, now) = (agent.player(), agent.ticks());
        if player.pos.distance(anchor) > 1.0 || IDLE.contains(&*phase.lock()) {
            (anchor, since, idle_since) = (player.pos, now, now);
        }
        let held = agent.read(|body| {
            let slots = body.inventory().slots.iter();
            slots.map(|stack| stack.count).sum::<u32>()
        });
        if held != pack {
            (pack, idle_since) = (held, now);
        }
        if now % 200 == 0 || now - since == 400 {
            let blocks = agent.read(|body| body.placeable_blocks());
            let health = agent.read(|body| body.vitals().health);
            let (pos, phase) = (player.pos, *phase.lock());
            let name = bot.username();
            println!("{now:>6} {name} {phase} {pos:.1} {health:.0} hp {blocks}");
        }
        let mut moves = moves.lock();
        if now - since > moves.still {
            (moves.still, moves.still_in) = (now - since, *phase.lock());
        }
        moves.idle = moves.idle.max(now - idle_since);
        let is_dead = !agent.is_alive();
        if is_dead && !moves.is_out {
            let was_knocked = moves.hurt_at + 20 >= moves.grounded_at;
            moves.knocks.push(was_knocked);
        }
        moves.is_out = is_dead;
        if is_dead {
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
            idle: moves.idle as f64 / 20.0,
            knocks: moves.knocks,
        });
    }
    seats
}

/// @agent claude-opus-5-6
pub fn rounds() -> usize {
    env::var("ROUNDS").map_or(2, |rounds| rounds.parse().expect("a number"))
}

/// @agent claude-opus-5-6
pub async fn series<M: GameMode>(
    server: &Server,
    count: usize,
    limit: u32,
    judge: impl Judge,
    mode: impl Fn(usize) -> M + Clone + Send + Sync + 'static,
) -> Series {
    let haste = HastePlugin::from_env();
    server.console.run(&format!("tick rate {}", haste.rate));
    let barrier = Arc::new(Barrier::new(count + 1));
    let gate = Arc::clone(&barrier);
    let umpire = tokio::spawn(async move {
        let mut random = Rng::with_seed(7);
        let mut played = Vec::new();
        for round in 0..rounds() {
            gate.wait().await;
            let result = judge.round(round, &mut random).await;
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
    let complaints = server.console.complaints_after("Showing new title");
    let complaints = complaints
        .into_iter()
        .filter(|line| !line.contains("System chat"));
    let mut rounds = umpire.await.expect("the umpire sees the rounds through");
    for (round, played) in rounds.iter_mut().enumerate() {
        let mut knocks: Vec<_> = seats
            .iter()
            .map(|seats| seats[round].knocks.iter())
            .collect();
        for death in &mut played.deaths {
            let was_knocked = knocks[death.bot].next() == Some(&true);
            if death.cause == "void" && was_knocked {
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

/// @agent claude-opus-5-6
pub fn give(bot: usize, kit: &[&str]) -> Vec<String> {
    let give = |item: &&str| format!("item replace entity {} {item}", bot_name(bot));
    iter::once(format!("clear {}", bot_name(bot)))
        .chain(kit.iter().map(give))
        .collect()
}

/// @agent claude-opus-5-6
pub fn clear(floor: i32) -> impl Iterator<Item = String> {
    let layers = (floor - 12..floor + 24).step_by(4);
    layers.map(|low| format!("fill -40 {low} -40 40 {} 40 air", low + 3))
}
