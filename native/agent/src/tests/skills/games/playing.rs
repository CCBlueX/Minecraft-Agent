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

use crate::item::Enchantment;
use crate::math::DVec3;
use crate::skills::Profile;
use crate::skills::fight::Fight;
use crate::skills::games::blitz::Blitz;
use crate::skills::games::skywars::SkyWars;
use crate::skills::games::{Duels, Event, Host, Meaning, Outcome, Place, Signs};
use crate::tests::skills::puppet::{Puppet, Theater, ZOMBIE};
use std::sync::{Arc, Mutex};

/// @agent claude-opus-5-6
fn profile(id: i32, name: &str) -> Profile {
    Profile {
        id,
        name: name.into(),
        ..Profile::default()
    }
}

/// @agent claude-opus-5-6
fn duel(theater: &Theater) -> (Host, Arc<Mutex<Vec<Event>>>) {
    theater.give(&[(3, "stone_sword", 1)]);
    theater.puppet(|puppet| {
        puppet.meet(ZOMBIE, DVec3::new(3.5, 11.0, 0.5));
        puppet.screen.players = vec![profile(0, "Me"), profile(1, "Foe")];
    });
    let signs = Signs::new([
        (Meaning::Countdown, Place::Title, "{}"),
        (Meaning::Lobby, Place::Title, "Cancelled"),
        (Meaning::Started, Place::Title, "Fight!"),
        (Meaning::Won, Place::Title, "{me} wins"),
    ]);
    let events = Arc::new(Mutex::new(Vec::new()));
    let told = Arc::clone(&events);
    let host = Host::new(signs).seed(1).listen(move |event| {
        told.lock().expect("one thread").push(event.clone());
    });
    (host, events)
}

/// @agent claude-opus-5-6
fn show(theater: &mut Theater, title: &str) -> usize {
    let attacks = |puppet: &mut Puppet| {
        let attacks = puppet.actions.iter();
        attacks.filter(|action| action.contains("attack")).count()
    };
    let before = theater.puppet(|puppet| {
        puppet.screen.title = title.into();
        attacks(puppet)
    });
    for _ in 0..40 {
        theater.tick();
    }
    theater.puppet(attacks) - before
}

/// @agent claude-opus-5-6
#[test]
fn a_duel_is_fought_only_while_it_runs() {
    let mut theater = Theater::on_stone();
    let (host, events) = duel(&theater);
    let outcome = Arc::new(Mutex::new(None));
    let told = Arc::clone(&outcome);
    let run = theater.agent.start(|agent| async move {
        let played = agent.play(Duels::default(), host).await;
        *told.lock().expect("one thread") = Some(played);
    });
    assert_eq!(show(&mut theater, ""), 0);
    assert_eq!(show(&mut theater, "3"), 0);
    let held = theater.puppet(|puppet| puppet.inventory.selected);
    assert_eq!(held, 3);
    assert_eq!(show(&mut theater, "Cancelled"), 0);
    assert_eq!(show(&mut theater, "2"), 0);
    assert!(show(&mut theater, "Fight!") > 0);
    show(&mut theater, "Me wins");
    assert!(run.is_done());
    assert_eq!(*outcome.lock().expect("one thread"), Some(Outcome::Won));
    let events = events.lock().expect("one thread");
    let phases = events.iter().filter_map(|event| match event {
        Event::Phase(phase) => Some(*phase),
        _ => None,
    });
    let phases: Vec<&str> = phases.collect();
    let expected = [
        "Waiting",
        "Countdown",
        "Waiting",
        "Countdown",
        "Fighting",
        "Ended",
    ];
    assert_eq!(phases, expected);
    let hunts = theater
        .agent
        .tasks(|tasks| tasks.get_mut::<Fight>().map(|fight| fight.rules.hunts));
    assert!(hunts.is_none_or(|hunts| hunts));
}

/// @agent claude-opus-5-6
#[test]
fn a_dead_bot_is_out_until_the_round_ends() {
    let mut theater = Theater::on_stone();
    let (host, events) = duel(&theater);
    let run = theater.agent.start(|agent| async move {
        agent.play(Duels::default(), host).await;
    });
    show(&mut theater, "");
    show(&mut theater, "Fight!");
    theater.puppet(|puppet| puppet.vitals.health = 0.0);
    theater.tick();
    theater.tick();
    theater.puppet(|puppet| puppet.vitals.health = 20.0);
    assert_eq!(show(&mut theater, ""), 0);
    assert!(!run.is_done());
    let events = events.lock().expect("one thread");
    assert!(events.contains(&Event::Phase("Out")), "{events:?}");
}

/// @agent claude-opus-5-6
#[test]
pub fn a_bot_on_an_empty_island_goes_for_the_foe() {
    let mut theater = Theater::on_stone();
    let (host, events) = duel(&theater);
    let mode = SkyWars::new(Vec::new(), Some(DVec3::new(6.5, 11.0, 0.5)));
    let run = theater.agent.start(|agent| async move {
        agent.play(mode, host).await;
    });
    show(&mut theater, "1");
    let attacks: usize = (0..3).map(|_| show(&mut theater, "Fight!")).sum();
    assert!(attacks > 0);
    show(&mut theater, "Me wins");
    assert!(run.is_done());
    let events = events.lock().expect("one thread");
    assert!(events.contains(&Event::Phase("Fighting")), "{events:?}");
}

/// @agent claude-opus-5-6
#[test]
fn a_foe_last_seen_in_the_air_is_sought_on_the_ground() {
    let mut theater = Theater::on_stone();
    let (host, events) = duel(&theater);
    theater.give(&[(4, "cobblestone", 64)]);
    theater.puppet(|puppet| {
        let mut sword = puppet.inventory.get(3).clone();
        sword.enchantments = Some([(Enchantment::Sharpness, 20)].into());
        puppet.set_slot(3, sword);
    });
    let run = theater.agent.start(|agent| async move {
        agent.play(Blitz::default(), host).await;
    });
    show(&mut theater, "1");
    theater.puppet(|puppet| {
        puppet.entities[0].pos = DVec3::new(14.5, 30.0, 0.5);
        puppet.screen.title = "Fight!".into();
    });
    for _ in 0..16 {
        theater.tick();
    }
    theater.puppet(|puppet| puppet.entities.clear());
    let highest = (0..10).map(|_| {
        show(&mut theater, "Fight!");
        theater.agent.player().pos.y
    });
    assert!(highest.fold(0.0, f64::max) < 13.0);
    let events = events.lock().expect("one thread");
    assert!(events.contains(&Event::Phase("Seeking")), "{events:?}");
    drop(run);
}
