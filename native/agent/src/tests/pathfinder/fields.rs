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

use super::field::random_flood;
use crate::math::IVec3;
use crate::pathfinder::field::{Backend, Choice, Cpu, Fields, Flood, Reason, Settings};
use crate::pathfinder::space::Bricks;
use fastrand::Rng;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;

/// @agent claude-opus-5-6
fn fields(choice: Choice) -> Fields {
    Fields::new(Settings {
        choice,
        with_software: true,
        with_integrated: true,
    })
}

/// @agent claude-opus-5-6
fn open_flood(bricks: IVec3) -> Flood {
    let mut open = Bricks::empty(IVec3::ZERO, bricks * 4);
    let size: IVec3 = open.size() * 4;
    for cell in 0..size.element_product() {
        let at = IVec3::new(
            cell % size.x,
            cell / size.x % size.y,
            cell / size.x / size.y,
        );
        open.set(at);
    }
    let mut goals = Bricks::empty(IVec3::ZERO, size);
    goals.set(IVec3::ONE);
    Flood {
        open: Arc::new(open),
        goals,
        until: None,
        cancel: None,
    }
}

#[test]
fn stays_on_the_cpu_when_asked_or_small() {
    let mut random = Rng::with_seed(7);
    let flood = random_flood(&mut random);
    let filled = fields(Choice::Cpu).fill(&flood).expect("nothing cancels");
    assert_eq!(filled.report.backend, Backend::Cpu);
    assert_eq!(filled.report.reason, Reason::Asked);
    let filled = fields(Choice::Auto).fill(&flood).expect("nothing cancels");
    assert_eq!(filled.report.backend, Backend::Cpu);
    assert_eq!(filled.report.reason, Reason::Small);
    assert_eq!(filled.report.cells, filled.levels.reached());
}

#[test]
fn stops_when_cancelled() {
    let mut flood = open_flood(IVec3::splat(4));
    flood.cancel = Some(Arc::new(AtomicBool::new(true)));
    for choice in [Choice::Cpu, Choice::Gpu, Choice::Auto] {
        assert!(fields(choice).fill(&flood).is_none());
    }
}

#[cfg(not(feature = "gpu"))]
#[test]
fn has_no_gpu() {
    let flood = open_flood(IVec3::splat(4));
    let filled = fields(Choice::Gpu).fill(&flood).expect("nothing cancels");
    assert_eq!(filled.report.backend, Backend::Cpu);
    assert_eq!(filled.report.reason, Reason::Missing);
    assert_eq!(Some(filled.levels), Cpu::default().fill(&flood));
}

#[cfg(feature = "gpu")]
#[test]
fn gpu_counts_like_the_cpu() {
    let fields = fields(Choice::Gpu);
    let mut random = Rng::with_seed(8);
    let mut cpu = Cpu::default();
    for index in 0..200 {
        let flood = random_flood(&mut random);
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(filled.report.backend, Backend::Gpu);
        assert_eq!(Some(filled.levels), cpu.fill(&flood), "{index}");
    }
    let flood = open_flood(IVec3::new(40, 20, 40));
    let filled = fields.fill(&flood).expect("nothing cancels it");
    assert_eq!(filled.report.backend, Backend::Gpu);
    assert_eq!(Some(filled.levels), cpu.fill(&flood));
}

#[cfg(feature = "gpu")]
#[test]
fn goes_on_when_the_device_is_lost() {
    let fields = fields(Choice::Gpu);
    let flood = open_flood(IVec3::new(9, 5, 7));
    let expected = Cpu::default().fill(&flood);
    let filled = fields.fill(&flood).expect("nothing cancels it");
    assert_eq!(filled.report.backend, Backend::Gpu);
    fields.driver().lose();
    for _ in 0..3 {
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(filled.report.backend, Backend::Cpu);
        assert_eq!(filled.report.reason, Reason::Lost);
        assert_eq!(Some(filled.levels), expected);
    }
}

#[cfg(feature = "gpu")]
#[test]
fn refuses_software_adapters() {
    let fields = Fields::new(Settings {
        choice: Choice::Gpu,
        ..Settings::default()
    });
    let flood = open_flood(IVec3::new(9, 5, 7));
    let filled = fields.fill(&flood).expect("nothing cancels it");
    if filled.report.backend == Backend::Cpu {
        assert_eq!(filled.report.reason, Reason::Missing);
    }
    assert_eq!(Some(filled.levels), Cpu::default().fill(&flood));
}

#[cfg(feature = "gpu")]
#[test]
fn chooses_by_time() {
    let fields = fields(Choice::Auto);
    let flood = open_flood(IVec3::new(48, 32, 48));
    let mut reasons = Vec::new();
    for _ in 0..6 {
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(Some(filled.levels), Cpu::default().fill(&flood));
        reasons.push(filled.report.reason);
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
    assert!(!reasons.contains(&Reason::Asked), "{reasons:?}");
    assert!(!reasons.contains(&Reason::Missing), "{reasons:?}");
}
