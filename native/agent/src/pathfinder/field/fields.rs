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

use super::cpu::Progress;
#[cfg(feature = "gpu")]
use super::driver::Driver;
use super::pace::{Forecast, Pace, Work};
use super::{Cpu, Flood, Levels};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum Choice {
    Cpu,
    Gpu,
    #[default]
    Auto,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Settings {
    pub choice: Choice,
    pub with_software: bool,
    pub with_integrated: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum Backend {
    Cpu,
    Gpu,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum Reason {
    #[default]
    Asked,
    Small,
    Faster,
    Slower,
    Starting,
    Missing,
    Busy,
    Late,
    Lost,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Stages {
    pub upload: Duration,
    pub flooding: Duration,
    pub work: Option<Duration>,
    pub readback: Duration,
    pub rounds: u32,
    pub visits: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Report {
    pub backend: Backend,
    pub reason: Reason,
    pub cpu_time: Duration,
    pub gpu_time: Duration,
    pub took: Duration,
    pub cells: usize,
    pub levels: u32,
    pub stages: Option<Stages>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Filled {
    pub levels: Levels,
    pub report: Report,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Fields {
    settings: Settings,
    spare: Mutex<Vec<Cpu>>,
    pace: Mutex<Pace>,
}

impl Fields {
    pub fn new(settings: Settings) -> Self {
        Self {
            settings,
            ..Self::default()
        }
    }

    #[cfg(all(test, feature = "gpu"))]
    pub(crate) fn pace(&self) -> MutexGuard<'_, Pace> {
        lock(&self.pace)
    }

    pub fn settings(&self) -> Settings {
        self.settings
    }

    pub fn stop_gpu() {
        #[cfg(feature = "gpu")]
        Driver::shared().stop();
    }

    pub fn fill(&self, flood: &Flood) -> Option<Filled> {
        let began = Instant::now();
        let mut cpu = lock(&self.spare).pop().unwrap_or_default();
        let filled = self.fill_with(&mut cpu, flood, began);
        lock(&self.spare).push(cpu);
        filled
    }

    fn fill_with(&self, cpu: &mut Cpu, flood: &Flood, began: Instant) -> Option<Filled> {
        let choice = match flood.goals.later.is_empty() {
            true => self.settings.choice,
            false => Choice::Cpu,
        };
        let mut guess = Guess {
            reason: if choice == Choice::Auto {
                Reason::Small
            } else {
                Reason::Asked
            },
            ..Guess::default()
        };
        if choice == Choice::Gpu {
            match self.fill_on_gpu(flood, Duration::from_secs(10)) {
                Ok(found) => return Some(self.filled_on_gpu(flood, guess, found, began)),
                Err(reason) => guess.reason = reason?,
            }
        }
        cpu.start(flood);
        let mut check = match choice {
            Choice::Auto => 1 << 15,
            _ => usize::MAX,
        };
        let forecast = Forecast::new(flood);
        loop {
            match cpu.advance(flood, check) {
                Progress::Cancelled => return None,
                Progress::Done => break,
                Progress::Working => {}
            }
            let pace = *lock(&self.pace);
            if guess.consider(&pace, &forecast, cpu.reached(), || flood.open.count()) {
                let limit = guess.gpu_time * 2 + Duration::from_millis(5);
                match self.fill_on_gpu(flood, limit) {
                    Ok(found) => {
                        guess.reason = Reason::Faster;
                        return Some(self.filled_on_gpu(flood, guess, found, began));
                    }
                    Err(reason) => guess.reason = reason?,
                }
                if guess.reason == Reason::Late {
                    lock(&self.pace).learn_late();
                }
                check = usize::MAX;
            } else {
                check *= 2;
            }
        }
        if guess.reason == Reason::Slower {
            lock(&self.pace).forget();
        }
        Some(self.filled_on_cpu(cpu, flood, guess, began))
    }

    #[cfg(feature = "gpu")]
    fn fill_on_gpu(
        &self,
        flood: &Flood,
        limit: Duration,
    ) -> Result<(Levels, Stages), Option<Reason>> {
        Driver::shared().fill(self.settings, flood, limit)
    }

    #[cfg(not(feature = "gpu"))]
    fn fill_on_gpu(&self, _: &Flood, _: Duration) -> Result<(Levels, Stages), Option<Reason>> {
        Err(Some(Reason::Missing))
    }

    fn filled_on_gpu(
        &self,
        flood: &Flood,
        guess: Guess,
        (levels, stages): (Levels, Stages),
        began: Instant,
    ) -> Filled {
        if stages.rounds > 0 {
            lock(&self.pace).learn_gpu(&done(flood, &levels), &stages);
        }
        let mut report = guess.report(Backend::Gpu, &levels, began);
        report.stages = Some(stages);
        Filled { levels, report }
    }

    fn filled_on_cpu(&self, cpu: &mut Cpu, flood: &Flood, guess: Guess, began: Instant) -> Filled {
        let levels = cpu.finish(flood);
        let report = guess.report(Backend::Cpu, &levels, began);
        let is_plain = flood.goals.later.is_empty();
        if is_plain && matches!(guess.reason, Reason::Asked | Reason::Small | Reason::Slower) {
            lock(&self.pace).learn_cpu(&done(flood, &levels), report.took);
        }
        Filled { levels, report }
    }
}

/// @agent claude-opus-5-6
fn done(flood: &Flood, levels: &Levels) -> Work {
    Work {
        bricks: flood.open.cells().len() as f64,
        cells: levels.reached() as f64,
        steps: f64::from(levels.count()),
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Guess {
    pub reason: Reason,
    pub cpu_time: Duration,
    pub gpu_time: Duration,
}

impl Guess {
    pub fn consider(
        &mut self,
        pace: &Pace,
        forecast: &Forecast,
        reached: &[usize],
        open: impl FnOnce() -> usize,
    ) -> bool {
        let rest = forecast.rest(reached, open);
        let all = Work {
            cells: rest.cells + reached[reached.len() - 1] as f64,
            steps: rest.steps + reached.len() as f64,
            ..rest
        };
        self.reason = Reason::Slower;
        self.cpu_time = pace.cpu(&all);
        self.gpu_time = pace.gpu(&all);
        let rest = pace.cpu(&rest);
        let least = Duration::from_millis(3);
        rest > self.gpu_time.mul_f64(1.5) + (self.cpu_time - rest) / 2 + least
    }

    fn report(&self, backend: Backend, levels: &Levels, began: Instant) -> Report {
        Report {
            backend,
            reason: self.reason,
            cpu_time: self.cpu_time,
            gpu_time: self.gpu_time,
            took: began.elapsed(),
            cells: levels.reached(),
            levels: levels.count(),
            stages: None,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}
