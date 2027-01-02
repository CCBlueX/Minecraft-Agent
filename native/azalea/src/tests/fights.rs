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

use super::server::{CorrectionPlugin, Corrections, GROUND, Server, bot_name, join, shifted};
use crate::AgentPlugins;
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::app::{App, Plugin, Update};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::entity::LocalEntity;
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::game::ServerboundGamePacket;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::skills::fight::{Decision, Skill};
use minecraft_agent::skills::{Agent, Obstacle, SkillLevel};
use parking_lot::Mutex;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Barrier;

const SWORDS: &[&str] = &[
    "hotbar.0 with diamond_sword",
    "weapon.offhand with shield",
    "armor.head with iron_helmet",
    "armor.chest with iron_chestplate",
    "armor.legs with iron_leggings",
    "armor.feet with iron_boots",
];

const SPEARS: &[&str] = &[
    "hotbar.0 with diamond_spear",
    "armor.chest with iron_chestplate",
];

const LONG_SWORDS: &[&str] = &[
    "hotbar.0 with diamond_sword[attack_range={min_reach:2.5,max_reach:5.0,hitbox_margin:0.0}]",
    "armor.chest with iron_chestplate",
];

const BOWS: &[&str] = &["hotbar.0 with bow", "hotbar.1 with arrow 64"];

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
struct Strikes {
    tick: u64,
    at: Vec<u64>,
}

/// @agent claude-opus-5-6
struct StrikePlugin;

impl Plugin for StrikePlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(Update, add_strikes)
            .add_systems(GameTick, count_ticks)
            .add_observer(log_strikes);
    }
}

/// @agent claude-opus-5-6
fn add_strikes(bots: Query<Entity, (With<LocalEntity>, Without<Strikes>)>, mut commands: Commands) {
    for bot in &bots {
        commands.entity(bot).insert(Strikes::default());
    }
}

/// @agent claude-opus-5-6
fn count_ticks(mut bots: Query<&mut Strikes>) {
    for mut strikes in &mut bots {
        strikes.tick += 1;
    }
}

/// @agent claude-opus-5-6
fn log_strikes(sent: On<SendGamePacketEvent>, mut bots: Query<&mut Strikes>) {
    let is_strike = match &sent.packet {
        ServerboundGamePacket::Attack(_) => true,
        ServerboundGamePacket::PlayerAction(packet) => packet.action == Action::Stab,
        _ => false,
    };
    if is_strike && let Ok(mut strikes) = bots.get_mut(sent.sent_by) {
        let tick = strikes.tick;
        strikes.at.push(tick);
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    result: Result<(), Obstacle>,
    health: f32,
    ticks: u64,
    corrections: usize,
    strikes: Vec<u64>,
    shots: usize,
}

impl Report {
    fn least_gap(&self) -> u64 {
        let gaps = self.strikes.windows(2).map(|pair| pair[1] - pair[0]);
        gaps.min().unwrap_or(u64::MAX)
    }
}

/// @agent claude-opus-5-6
fn find(agent: &Agent, name: &str) -> Option<i32> {
    agent.read(|body| {
        let mut entities = body.entities().iter();
        let found = entities.find(|entity| body.catalog().entity_name(entity.kind) == name);
        found.map(|entity| entity.id)
    })
}

/// @agent claude-opus-5-6
async fn fight(bot: Client, foe: &'static str) -> Report {
    let agent = bot.agent();
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let (before, start) = (corrections(), agent.ticks());
    let shots = Arc::new(Mutex::new(0));
    let shown = Arc::clone(&shots);
    bot.with_fight(|fight| {
        fight.skill_level = SkillLevel::HARD;
        fight.listen(move |decision| {
            if decision == Decision::Use(Skill::Bow) {
                *shown.lock() += 1;
            }
        });
    });
    let run = bot.run(move |agent| async move {
        match find(&agent, foe) {
            Some(foe) => agent.fight(foe).await,
            None => Err(Obstacle::Escaped),
        }
    });
    let result = run.await.unwrap_or(Err(Obstacle::Died));
    let (corrections, ticks) = (corrections() - before, agent.ticks() - start);
    let health = agent.read(|body| body.vitals().health);
    bot.wait_ticks(10).await;
    Report {
        result,
        health,
        ticks,
        corrections,
        strikes: bot
            .component::<Strikes>()
            .map_or_else(|_| Vec::new(), |strikes| strikes.at.clone()),
        shots: *shots.lock(),
    }
}

/// @agent claude-opus-5-6
async fn play(
    name: &str,
    count: usize,
    kit: &'static [&'static str],
    summon: Option<&'static str>,
) -> Vec<Report> {
    let server = Server::start(name);
    for command in ["forceload add -16 -16 47 15", "time set midnight"] {
        server.console.run(command);
    }
    let is_apart = kit == BOWS;
    let (height, far) = if is_apart {
        (GROUND + 50, 22)
    } else {
        (GROUND, 16)
    };
    if is_apart {
        for x in [0, far] {
            let (west, east, floor) = (x - 5, x + 5, height - 1);
            let fill = format!("fill {west} {floor} -5 {east} {floor} 5 stone");
            server.console.run(&fill);
        }
    }
    server.console.run("gamerule fall_damage true");
    let console = server.console.clone();
    let barrier = Arc::new(Barrier::new(count));
    let foe = summon.map_or("player", |summon| {
        summon.split(' ').next().unwrap_or(summon)
    });
    let work = move |bot: Client, index| {
        let (console, barrier) = (console.clone(), Arc::clone(&barrier));
        Box::pin(async move {
            let name = bot_name(index);
            let (x, y_rot) = if index == 0 { (0, -90) } else { (far, 90) };
            console.run(&format!("tp {name} {x}.5 {height} 0.5 {y_rot} 0"));
            for item in kit {
                console.run(&format!("item replace entity {name} {item}"));
            }
            bot.wait_ticks(40).await;
            barrier.wait().await;
            console.run("difficulty normal");
            if let Some(summon) = summon {
                console.run(&shifted(&format!("summon {summon}"), 10));
            }
            bot.wait_ticks(20).await;
            fight(bot, foe).await
        }) as _
    };
    let plugins = (
        AgentPlugins,
        DefaultSwarmPlugins,
        CorrectionPlugin,
        StrikePlugin,
    );
    let reports = join(
        &server,
        count,
        plugins,
        Duration::from_secs(90),
        Arc::new(work),
    )
    .await;
    let complaints = server.console.complaints_after("Teleported");
    println!("{name}: {reports:#?}");
    assert!(complaints.is_empty(), "{complaints:#?}");
    reports
}

/// @agent claude-opus-5-6
async fn kill(name: &str, kit: &'static [&'static str], summon: &'static str) {
    let reports = play(name, 1, kit, Some(summon)).await;
    let report = &reports[0];
    assert_eq!(report.result, Ok(()));
    assert!(report.health > 8.0);
    assert_eq!(report.corrections, 0);
    assert!(report.least_gap() >= 10);
    assert!(report.ticks < 400);
}

/// @agent claude-opus-5-6
async fn duel(name: &str, kit: &'static [&'static str]) -> Vec<Report> {
    let reports = play(name, 2, kit, None).await;
    let died = |report: &Report| report.result == Err(Obstacle::Died);
    assert!(reports.iter().any(died));
    for report in &reports {
        assert!(report.result == Ok(()) || died(report));
        assert!(report.corrections <= usize::from(died(report)));
    }
    reports
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_kills_a_zombie() {
    kill("zombie", SWORDS, "zombie 0 0 0 {PersistenceRequired:1b}").await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_stabs_a_zombie_with_a_spear() {
    kill("spear", SPEARS, "zombie 0 0 0 {PersistenceRequired:1b}").await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_keeps_the_range_of_its_sword() {
    let zombie = "zombie 0 0 0 {PersistenceRequired:1b}";
    kill("range", LONG_SWORDS, zombie).await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_kills_a_skeleton() {
    kill(
        "skeleton",
        SWORDS,
        "skeleton 0 0 0 {PersistenceRequired:1b}",
    )
    .await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_kills_a_creeper() {
    kill("creeper", SWORDS, "creeper 0 0 0 {PersistenceRequired:1b}").await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn two_bots_duel_with_swords() {
    let reports = duel("swords", SWORDS).await;
    assert!(reports.iter().all(|report| report.least_gap() >= 10));
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn two_bots_duel_with_bows() {
    let reports = duel("bows", BOWS).await;
    assert!(reports.iter().all(|report| report.shots > 0));
}
