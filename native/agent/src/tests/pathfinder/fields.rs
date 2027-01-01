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
#[cfg(feature = "gpu")]
use super::field::random_late_flood;
use crate::math::IVec3;
use crate::pathfinder::field::{Backend, Choice, Cpu, Fields, Flood, Reason, Settings};
#[cfg(feature = "gpu")]
use crate::pathfinder::field::{Driver, Filled, Goals, Later, Pace, Stages, Work};
use crate::pathfinder::space::Bricks;
use fastrand::Rng;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;
#[cfg(feature = "gpu")]
use std::sync::{Mutex, MutexGuard, PoisonError};
#[cfg(feature = "gpu")]
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
fn fields(choice: Choice) -> Fields {
    Fields::new(Settings {
        choice,
        with_software: true,
        with_integrated: true,
    })
}

/// @agent claude-opus-5-6
#[cfg(feature = "gpu")]
fn take_gpu() -> MutexGuard<'static, ()> {
    static TURN: Mutex<()> = Mutex::new(());
    let turn = TURN.lock().unwrap_or_else(PoisonError::into_inner);
    Driver::shared().recover();
    turn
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
        goals: goals.into(),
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
    #[cfg(feature = "gpu")]
    let _turn = take_gpu();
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
    let _turn = take_gpu();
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
fn gpu_starts_later_goals_like_the_cpu() {
    let _turn = take_gpu();
    let fields = fields(Choice::Gpu);
    let mut random = Rng::with_seed(9);
    let mut cpu = Cpu::default();
    for index in 0..400 {
        let (flood, _) = random_late_flood(&mut random);
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(filled.report.backend, Backend::Gpu);
        assert_eq!(Some(filled.levels), cpu.fill(&flood), "{index}");
    }
}

#[cfg(feature = "gpu")]
#[test]
fn starts_later_goals_when_the_device_is_lost() {
    let _turn = take_gpu();
    let fields = fields(Choice::Gpu);
    let mut flood = open_flood(IVec3::new(40, 20, 40));
    let brick = flood.open.cells().len() - 1;
    let later = [(0, 0), (90, brick), (700, brick / 2)];
    let later = later.map(|(level, brick)| Later {
        level,
        brick,
        cells: 1,
    });
    flood.goals = Goals::new(&flood.open, later.to_vec());
    let expected = Cpu::default().fill(&flood);
    for share in [0.1, 0.3, 0.5, 0.7, 0.9] {
        Driver::shared().recover();
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(filled.report.backend, Backend::Gpu);
        assert_eq!(Some(&filled.levels), expected.as_ref());
        let device = Driver::shared().device().expect("it is ready");
        let wait = filled.report.took.mul_f64(share);
        let before = std::thread::scope(|scope| {
            scope.spawn(move || {
                std::thread::sleep(wait);
                device.destroy();
            });
            let fills = std::iter::repeat_with(|| {
                let filled = fields.fill(&flood).expect("nothing cancels it");
                assert_eq!(Some(&filled.levels), expected.as_ref());
                filled.report.reason
            });
            let fills = fills.take(20);
            fills.take_while(|reason| *reason != Reason::Lost).count()
        });
        assert!(before < 20, "{share}");
    }
}

#[cfg(feature = "gpu")]
#[test]
fn goes_on_when_the_device_is_lost() {
    let _turn = take_gpu();
    let fields = fields(Choice::Gpu);
    let flood = open_flood(IVec3::new(9, 5, 7));
    let expected = Cpu::default().fill(&flood);
    let filled = fields.fill(&flood).expect("nothing cancels it");
    assert_eq!(filled.report.backend, Backend::Gpu);
    Driver::shared().device().expect("it is ready").destroy();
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
    let _turn = take_gpu();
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
fn many_fields_share_a_device() {
    let _turn = take_gpu();
    let flood = open_flood(IVec3::new(9, 5, 7));
    let expected = Cpu::default().fill(&flood);
    std::thread::scope(|scope| {
        for _ in 0..4 {
            scope.spawn(|| {
                for _ in 0..50 {
                    let filled = fields(Choice::Gpu)
                        .fill(&flood)
                        .expect("nothing cancels it");
                    let reason = filled.report.reason;
                    assert!(matches!(reason, Reason::Asked | Reason::Busy), "{reason:?}");
                    assert_eq!(Some(&filled.levels), expected.as_ref());
                }
            });
        }
    });
}

#[cfg(feature = "gpu")]
#[test]
fn stays_on_the_cpu_once_stopped() {
    let _turn = take_gpu();
    Driver::shared().start(fields(Choice::Gpu).settings());
    Fields::stop_gpu();
    let flood = open_flood(IVec3::new(9, 5, 7));
    let filled = fields(Choice::Gpu)
        .fill(&flood)
        .expect("nothing cancels it");
    assert_eq!(filled.report.backend, Backend::Cpu);
    assert_eq!(filled.report.reason, Reason::Missing);
    assert_eq!(Some(filled.levels), Cpu::default().fill(&flood));
}

#[cfg(feature = "gpu")]
#[test]
fn chooses_by_time() {
    let _turn = take_gpu();
    let fields = fields(Choice::Auto);
    let flood = open_flood(IVec3::new(48, 32, 48));
    let mut reasons = Vec::new();
    for _ in 0..6 {
        let filled = fields.fill(&flood).expect("nothing cancels it");
        assert_eq!(Some(filled.levels), Cpu::default().fill(&flood));
        reasons.push(filled.report.reason);
        std::thread::sleep(Duration::from_millis(100));
    }
    assert!(!reasons.contains(&Reason::Asked), "{reasons:?}");
    assert!(!reasons.contains(&Reason::Missing), "{reasons:?}");
}

/// @agent claude-opus-5-6
#[cfg(feature = "gpu")]
fn fill_handed_over(flood: &Flood, cpu: Duration, gpu: Duration) -> Filled {
    let fields = fields(Choice::Auto);
    let cells = flood.open.count() as f64;
    let work = Work {
        bricks: flood.open.cells().len() as f64,
        cells,
        steps: f64::from((flood.open.size() * 4).element_sum()),
    };
    let stages = Stages {
        flooding: gpu,
        ..Stages::default()
    };
    let began = Instant::now();
    loop {
        *fields.pace() = Pace::default();
        for _ in 0..40 {
            fields.pace().learn_cpu(&work, cpu);
            fields.pace().learn_gpu(&work, &stages);
        }
        let filled = fields.fill(flood).expect("nothing cancels it");
        assert_eq!(Some(&filled.levels), Cpu::default().fill(flood).as_ref());
        if filled.report.reason != Reason::Starting || began.elapsed() > Duration::from_secs(20) {
            return filled;
        }
        std::thread::sleep(Duration::from_millis(10));
    }
}

#[cfg(feature = "gpu")]
#[test]
fn hands_over_to_the_gpu() {
    let _turn = take_gpu();
    let flood = open_flood(IVec3::new(24, 16, 24));
    let filled = fill_handed_over(&flood, Duration::from_secs(100), Duration::from_secs(5));
    assert_eq!(filled.report.backend, Backend::Gpu);
    assert_eq!(filled.report.reason, Reason::Faster);
}

#[cfg(feature = "gpu")]
#[test]
fn goes_on_when_the_gpu_is_late() {
    let _turn = take_gpu();
    let flood = open_flood(IVec3::new(24, 16, 24));
    let filled = fill_handed_over(&flood, Duration::from_secs(1), Duration::from_nanos(1));
    assert_eq!(filled.report.backend, Backend::Cpu);
    assert_eq!(filled.report.reason, Reason::Late);
}
