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

#[cfg(feature = "gpu")]
use super::driver::Driver;
use super::pace::{Pace, Work};
use super::{Cpu, Flood, Levels};
use std::sync::{Mutex, PoisonError};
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
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum Reason {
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
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Report {
    pub backend: Backend,
    pub reason: Reason,
    pub cpu_time: Duration,
    pub gpu_time: Duration,
    pub took: Duration,
    pub cells: usize,
    pub levels: u32,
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
    #[cfg(feature = "gpu")]
    driver: Driver,
}

impl Fields {
    pub fn new(settings: Settings) -> Self {
        Self {
            settings,
            ..Self::default()
        }
    }

    pub fn settings(&self) -> Settings {
        self.settings
    }

    #[cfg(feature = "gpu")]
    pub fn driver(&self) -> &Driver {
        &self.driver
    }

    pub fn fill(&self, flood: &Flood) -> Option<Filled> {
        let work = Work::expected(flood);
        let pace = *lock(&self.pace);
        let (cpu_time, gpu_time) = (pace.cpu(&work), pace.gpu(&work));
        let reason = match self.settings.choice {
            Choice::Cpu => Reason::Asked,
            Choice::Auto if cpu_time < Duration::from_millis(5) => Reason::Small,
            Choice::Auto if cpu_time < gpu_time * 2 => {
                lock(&self.pace).forget();
                Reason::Slower
            }
            choice => {
                let is_asked = choice == Choice::Gpu;
                let limit = if is_asked {
                    Duration::from_secs(10)
                } else {
                    gpu_time * 2
                };
                match self.fill_on_gpu(flood, limit) {
                    Ok((levels, took)) => {
                        let reason = if is_asked {
                            Reason::Asked
                        } else {
                            Reason::Faster
                        };
                        let times = (cpu_time, gpu_time, took);
                        return Some(self.filled(flood, Backend::Gpu, reason, levels, times));
                    }
                    Err(None) => return None,
                    Err(Some(reason)) => {
                        if reason == Reason::Late {
                            lock(&self.pace).learn_late();
                        }
                        reason
                    }
                }
            }
        };
        let mut cpu = lock(&self.spare).pop().unwrap_or_default();
        let began = Instant::now();
        let levels = cpu.fill(flood);
        let times = (cpu_time, gpu_time, began.elapsed());
        lock(&self.spare).push(cpu);
        Some(self.filled(flood, Backend::Cpu, reason, levels?, times))
    }

    #[cfg(feature = "gpu")]
    fn fill_on_gpu(
        &self,
        flood: &Flood,
        limit: Duration,
    ) -> Result<(Levels, Duration), Option<Reason>> {
        self.driver.fill(self.settings, flood, limit)
    }

    #[cfg(not(feature = "gpu"))]
    fn fill_on_gpu(&self, _: &Flood, _: Duration) -> Result<(Levels, Duration), Option<Reason>> {
        Err(Some(Reason::Missing))
    }

    fn filled(
        &self,
        flood: &Flood,
        backend: Backend,
        reason: Reason,
        levels: Levels,
        (cpu_time, gpu_time, took): (Duration, Duration, Duration),
    ) -> Filled {
        let cells = levels.reached();
        let work = Work::done(flood, cells, levels.count());
        let mut pace = lock(&self.pace);
        match backend {
            Backend::Cpu => pace.learn_cpu(&work, took),
            Backend::Gpu => pace.learn_gpu(&work, took),
        }
        drop(pace);
        let report = Report {
            backend,
            reason,
            cpu_time,
            gpu_time,
            took,
            cells,
            levels: levels.count(),
        };
        Filled { levels, report }
    }
}

/// @agent claude-opus-5-6
pub(super) fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}
