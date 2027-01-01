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

use crate::error::{Error, guard};
use crate::memory::{free, get_mut};
use minecraft_agent::pathfinder::field::{self, Choice, Fields, Settings};
use std::sync::Arc;
use std::time::Duration;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(C)]
pub struct Report {
    pub cpu_nanos: u64,
    pub gpu_nanos: u64,
    pub took_nanos: u64,
    pub cells: u64,
    pub levels: u32,
    pub backend: u8,
    pub reason: u8,
    pub reserved: [u8; 2],
}

impl From<&field::Report> for Report {
    fn from(report: &field::Report) -> Self {
        let nanos = |time: Duration| u64::try_from(time.as_nanos()).unwrap_or(u64::MAX);
        Self {
            cpu_nanos: nanos(report.cpu_time),
            gpu_nanos: nanos(report.gpu_time),
            took_nanos: nanos(report.took),
            cells: report.cells as u64,
            levels: report.levels,
            backend: report.backend as u8,
            reason: report.reason as u8,
            reserved: [0; 2],
        }
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fields_new(
    choice: u8,
    with_software: u8,
    with_integrated: u8,
    out: *mut *mut Arc<Fields>,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the fields")?;
        let choices = [Choice::Cpu, Choice::Gpu, Choice::Auto];
        let choice = choices.get(usize::from(choice)).ok_or(Error::Value {
            what: "choice of a backend",
            value: i64::from(choice),
        })?;
        let fields = Fields::new(Settings {
            choice: *choice,
            with_software: with_software != 0,
            with_integrated: with_integrated != 0,
        });
        *out = Box::into_raw(Box::new(Arc::new(fields)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fields_free(fields: *mut Arc<Fields>) -> i32 {
    unsafe { free(fields) }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub extern "C" fn ma_gpu_stop() -> i32 {
    guard(|| {
        Fields::stop_gpu();
        Ok(0)
    })
}
