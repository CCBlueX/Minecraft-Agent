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

use crate::math::{BlockPos, DVec3};
use crate::skills::Profile;
use crate::skills::games::bedwars::{BedWars, Match, Strategy, Team};
use crate::skills::games::{Event, Host, Meaning, Place, Signs};
use crate::skills::shop::{Catalogue, Currency, Offer};
use crate::testing::{AIR, BED, STONE, WOOL};
use crate::tests::skills::puppet::{Theater, ZOMBIE};
use rstest::rstest;
use std::sync::{Arc, Mutex};

const OWN: [BlockPos; 2] = [BlockPos::new(-3, 11, 0), BlockPos::new(-4, 11, 0)];
const FOE: [BlockPos; 2] = [BlockPos::new(13, 11, 0), BlockPos::new(14, 11, 0)];

/// @agent claude-opus-5-6
fn field(is_bridged: bool) -> Theater {
    Theater::new(BlockPos::new(0, 11, 0), |pos| {
        let is_island = pos.x.abs() <= 4 || (12..=18).contains(&pos.x);
        let is_ground = pos.y == 10 && pos.z.abs() <= 6 && (is_island || is_bridged);
        match pos {
            _ if OWN.contains(&pos) || FOE.contains(&pos) => BED,
            _ if is_ground => STONE,
            _ => AIR,
        }
    })
}

/// @agent claude-opus-5-6
fn start(theater: &mut Theater, strategy: Strategy) -> Arc<Mutex<Vec<Event>>> {
    let teams = [("red", "red"), ("blue", "blue")];
    let teams = teams.map(|(name, color)| Team::new(name, color, &format!("{name} lost")));
    let catalogue = Catalogue {
        items: vec![Offer::item("white_wool", 16, Currency::Iron, 4)],
        ..Catalogue::default()
    };
    theater.puppet(|puppet| {
        puppet.screen.players = vec![Profile {
            id: 0,
            name: "Me".into(),
            team: Some("red".into()),
            ..Profile::default()
        }];
    });
    let mut mode = BedWars::new(teams.into(), catalogue, Match::default());
    mode.strategy = strategy;
    let signs = Signs::new([(Meaning::Started, Place::Title, "Fight!")]);
    let events = Arc::new(Mutex::new(Vec::new()));
    let told = Arc::clone(&events);
    let host = Host::new(signs).seed(1).listen(move |event| {
        told.lock().expect("one thread").push(event.clone());
    });
    let run = theater.agent.start(|agent| async move {
        agent.play(mode, host).await;
    });
    run.detach();
    theater.tick();
    theater.puppet(|puppet| puppet.screen.title = "Fight!".into());
    events
}

/// @agent claude-opus-5-6
fn count(theater: &Theater, block: u16) -> usize {
    let cells = (0..20 * 9 * 4)
        .map(|cell| BlockPos::new(cell % 20 - 12, 11 + cell / 180, cell / 20 % 9 - 4));
    let cells: Vec<BlockPos> = cells.collect();
    theater.puppet(|puppet| {
        cells
            .iter()
            .filter(|pos| puppet.state(**pos) == block)
            .count()
    })
}

/// @agent claude-opus-5-6
#[test]
pub fn a_bot_covers_its_bed_with_wool() {
    let mut theater = field(false);
    theater.give(&[(0, "white_wool", 64)]);
    let events = start(&mut theater, Strategy::HoldBase);
    for _ in 0..1200 {
        theater.tick();
    }
    let covered = count(&theater, WOOL);
    assert!(covered >= 8, "{covered} of {:?}", events.lock().unwrap());
    assert_eq!(theater.puppet(|puppet| puppet.state(OWN[0])), BED);
}

/// @agent claude-opus-5-6
#[rstest]
#[case::empty(false)]
#[case::guarded(true)]
fn a_rusher_breaks_the_other_bed(#[case] is_guarded: bool) {
    let mut theater = field(true);
    theater.give(&[(0, "white_wool", 64)]);
    let events = start(&mut theater, Strategy::Rush);
    if is_guarded {
        theater.puppet(|puppet| {
            puppet.meet(ZOMBIE, DVec3::new(15.5, 11.0, 1.5));
            puppet.screen.players.push(Profile {
                id: 1,
                name: "Foe".into(),
                team: Some("blue".into()),
                ..Profile::default()
            });
        });
    }
    let is_standing = |theater: &Theater| {
        theater.puppet(|puppet| FOE.iter().all(|half| puppet.state(*half) == BED))
    };
    for _ in 0..600 {
        if !is_standing(&theater) {
            break;
        }
        theater.tick();
    }
    assert!(!is_standing(&theater), "{:?}", events.lock().unwrap());
    assert!(theater.puppet(|puppet| OWN.iter().all(|half| puppet.state(*half) == BED)));
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_without_blocks_jumps_off_to_respawn() {
    let mut theater = field(false);
    let events = start(&mut theater, Strategy::HoldBase);
    for _ in 0..80 {
        theater.tick();
    }
    theater.puppet(|puppet| puppet.player.pos = DVec3::new(16.5, 11.0, 3.5));
    let mut lowest = f64::INFINITY;
    for _ in 0..1200 {
        theater.tick();
        lowest = theater.puppet(|puppet| lowest.min(puppet.player.pos.y));
        if lowest < 5.0 {
            return;
        }
    }
    let pos = theater.puppet(|puppet| puppet.player.pos);
    panic!("it stays at {pos}: {:?}", events.lock().unwrap());
}
