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

use crate::pathfinder::field::{Forecast, Guess, Pace, Stages, Work};
use std::cell::OnceCell;
use std::time::Duration;

/// @agent claude-opus-5-6
struct Recording {
    name: String,
    work: Work,
    open: usize,
    reached: Vec<usize>,
    cpu: Duration,
    gpu: Duration,
}

impl Recording {
    fn read(line: &str) -> Option<Self> {
        let mut words = line.split(' ');
        let name = format!("{} {}", words.next()?, words.next()?);
        let mut number = || words.next()?.parse::<f64>().ok();
        let (bricks, open, steps) = (number()?, number()?, number()?);
        let mut time = || Some(Duration::from_secs_f64(number()? / 1E3));
        let (cpu, gpu) = (time()?, time()?);
        let cells: Vec<f64> = std::iter::from_fn(number).collect();
        let reached = (0..=steps as usize).map(|step| {
            let (from, next) = (step / 8, (step / 8 + 1).min(cells.len() - 1));
            let width = (steps - from as f64 * 8.0).clamp(1.0, 8.0);
            let share = (step % 8) as f64 / width;
            (cells[from] + (cells[next] - cells[from]) * share) as usize
        });
        Some(Self {
            name,
            work: Work {
                bricks,
                cells: *cells.last()?,
                steps,
            },
            open: open as usize,
            reached: reached.collect(),
            cpu,
            gpu,
        })
    }

    fn all() -> Vec<Self> {
        let lines = include_str!("../../../testdata/floods.txt").lines();
        lines
            .map(|line| Self::read(line).expect("the recording is complete"))
            .collect()
    }

    fn choose(&self, pace: &Pace) -> Option<usize> {
        let forecast = Forecast {
            bricks: self.work.bricks,
            way: 0.0,
            open: OnceCell::new(),
        };
        let checks = std::iter::successors(Some(1 << 15), |cells| Some(cells * 2));
        let steps = checks.map(|cells| self.reached.partition_point(|reached| *reached < cells));
        let mut steps = steps.take_while(|step| *step < self.reached.len() - 1);
        steps.find(|step| {
            let reached = &self.reached[..=*step];
            Guess::default().consider(pace, &forecast, reached, || self.open)
        })
    }
}

/// @agent claude-opus-5-6
fn learned(recording: &Recording, gpu: Duration) -> Pace {
    let mut pace = Pace::default();
    let stages = Stages {
        flooding: gpu,
        ..Stages::default()
    };
    for _ in 0..30 {
        pace.learn_cpu(&recording.work, recording.cpu);
        pace.learn_gpu(&recording.work, &stages);
    }
    pace
}

#[test]
fn hands_over_floods_the_gpu_fills_faster() {
    for recording in Recording::all() {
        for share in [0.1, 0.25, 0.5, 0.7, 1.0, 1.4, 2.0, 4.0, 8.0] {
            let gpu = recording.gpu.mul_f64(share);
            let step = recording.choose(&learned(&recording, gpu));
            let took = step.map_or(recording.cpu, |step| {
                let done = recording.reached[step] as f64 / recording.work.cells;
                recording.cpu.mul_f64(done) + gpu
            });
            let (name, cpu) = (&recording.name, recording.cpu);
            assert!(
                took <= cpu.mul_f64(1.2),
                "{name}: {step:?} {took:?} {cpu:?}"
            );
            if cpu > Duration::from_millis(10) && gpu * 3 <= cpu {
                assert!(step.is_some(), "{name}: {cpu:?} {gpu:?}");
            }
        }
    }
}

#[test]
fn tries_a_slow_gpu_again() {
    let recordings = Recording::all();
    let recording = &recordings[2];
    let mut pace = learned(recording, recording.cpu * 4);
    assert_eq!(recording.choose(&pace), None);
    let again = (0..500).any(|_| {
        pace.forget();
        recording.choose(&pace).is_some()
    });
    assert!(again);
    pace.learn_late();
    assert_eq!(recording.choose(&pace), None);
}
