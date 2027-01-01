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

use super::{Arena, Bout, Scenario};
use std::fmt::{Display, Formatter, Result};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::thread;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Table {
    pub rows: Vec<(&'static str, Vec<Bout>)>,
}

/// @agent claude-opus-5-6
pub fn duels(scenarios: &[Scenario], seeds: u64, threads: usize) -> Table {
    let next = AtomicUsize::new(0);
    let count = scenarios.len() * seeds as usize;
    let play = || {
        let mut played = Vec::new();
        loop {
            let index = next.fetch_add(1, Ordering::Relaxed);
            if index >= count {
                return played;
            }
            let scenario = scenarios[index / seeds as usize];
            let seed = index as u64 % seeds + 1;
            played.push((index, Arena::new(scenario, seed).fight()));
        }
    };
    let mut bouts: Vec<(usize, Bout)> = thread::scope(|scope| {
        let workers: Vec<_> = (0..threads).map(|_| scope.spawn(play)).collect();
        let played = workers.into_iter().map(|worker| worker.join());
        played
            .flat_map(|played| played.expect("a bout ends"))
            .collect()
    });
    bouts.sort_unstable_by_key(|(index, _)| *index);
    let rows = scenarios.iter().zip(bouts.chunks(seeds.max(1) as usize));
    Table {
        rows: rows
            .map(|(scenario, bouts)| (scenario.name, bouts.iter().map(|(_, bout)| *bout).collect()))
            .collect(),
    }
}

impl Table {
    pub fn checksum(&self) -> u64 {
        let bouts = self.rows.iter().flat_map(|(_, bouts)| bouts);
        let parts = bouts.flat_map(|bout| {
            [
                u64::from(bout.is_won),
                u64::from(bout.is_drawn),
                u64::from(bout.ticks),
                bout.health.to_bits(),
                bout.their_health.to_bits(),
                bout.void_deaths as u64,
                bout.their_void_deaths as u64,
            ]
        });
        parts.fold(0xcbf2_9ce4_8422_2325, |sum, part| {
            (sum ^ part).wrapping_mul(0x0100_0000_01b3).rotate_left(23)
        })
    }
}

/// @agent claude-opus-5-6
fn row(name: &str, bouts: &[Bout], formatter: &mut Formatter) -> Result {
    let count = bouts.len().max(1) as f64;
    let mean = |value: &dyn Fn(&Bout) -> f64| bouts.iter().map(value).sum::<f64>() / count;
    let share = |value: &dyn Fn(&Bout) -> f64| 100.0 * mean(value);
    writeln!(
        formatter,
        "| {name} | {:.1}% | {:.1}% | {:.1}% | {:.1}% | {:.1} | {:.1} | {:.0} |",
        share(&|bout| f64::from(u8::from(bout.is_won))),
        share(&|bout| f64::from(u8::from(bout.is_drawn))),
        share(&|bout| bout.void_deaths as f64),
        share(&|bout| bout.their_void_deaths as f64),
        mean(&|bout| bout.health),
        mean(&|bout| bout.their_health),
        mean(&|bout| f64::from(bout.ticks)),
    )
}

impl Display for Table {
    fn fmt(&self, formatter: &mut Formatter) -> Result {
        writeln!(
            formatter,
            "| scenario | wins | draws | void deaths | their void deaths | health | their health | ticks |"
        )?;
        writeln!(formatter, "|---|---:|---:|---:|---:|---:|---:|---:|")?;
        for (name, bouts) in &self.rows {
            row(name, bouts, formatter)?;
        }
        let all: Vec<Bout> = self
            .rows
            .iter()
            .flat_map(|(_, bouts)| bouts)
            .copied()
            .collect();
        row("all", &all, formatter)
    }
}
