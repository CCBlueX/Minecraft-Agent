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

use crate::math::{BlockPos, IVec3};
use crate::pathfinder::field::{Cpu, Flood, Goals, Later, Levels};
use crate::pathfinder::space::Bricks;
use fastrand::Rng;
use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, VecDeque};
use std::sync::Arc;

const SIDES: [IVec3; 6] = [
    IVec3::X,
    IVec3::NEG_X,
    IVec3::Y,
    IVec3::NEG_Y,
    IVec3::Z,
    IVec3::NEG_Z,
];

/// @agent claude-opus-5-6
pub(super) fn random_flood(random: &mut Rng) -> Flood {
    let size = IVec3::new(random.i32(1..9), random.i32(1..9), random.i32(1..9)) * 4;
    let min = IVec3::new(
        random.i32(-40..40),
        random.i32(-40..40),
        random.i32(-40..40),
    );
    let mut pos = || {
        let at = IVec3::new(
            random.i32(0..size.x),
            random.i32(0..size.y),
            random.i32(0..size.z),
        );
        min + at
    };
    let (goal, other, until) = (pos(), pos(), pos());
    let share = random.f32() * 0.6 + 0.4;
    let mut open = Bricks::empty(min, size);
    for cell in 0..size.element_product() {
        let at = IVec3::new(
            cell % size.x,
            cell / size.x % size.y,
            cell / size.x / size.y,
        );
        if random.f32() < share {
            open.set(min + at);
        }
    }
    let mut goals = Bricks::empty(min, size);
    goals.set(goal);
    goals.set(other);
    Flood {
        open: Arc::new(open),
        goals: goals.into(),
        until: random.bool().then_some(until),
        cancel: None,
    }
}

/// @agent claude-opus-5-6
pub(super) fn random_late_flood(random: &mut Rng) -> (Flood, HashMap<BlockPos, u32>) {
    let mut flood = random_flood(random);
    let all: Vec<_> = cells(&flood.open).collect();
    let (least, most) = (random.u32(0..50), random.u32(1..120));
    let mut behind = HashMap::new();
    let mut goals = Vec::new();
    for _ in 0..random.usize(1..40) {
        let pos = all[random.usize(..all.len())];
        if flood.open.contains(pos) && !behind.contains_key(&pos) {
            let level = least + random.u32(0..most);
            let (brick, bit) = flood.open.place(pos).expect("it is inside");
            goals.push(Later {
                level,
                brick,
                cells: 1 << bit,
            });
            behind.insert(pos, level);
        }
    }
    let least = behind.values().copied().min().unwrap_or(0);
    for level in behind.values_mut() {
        *level = (*level - least) / 4 * 4;
    }
    flood.goals = Goals::new(&flood.open, goals);
    (flood, behind)
}

/// @agent claude-opus-5-6
fn cells(bricks: &Bricks) -> impl Iterator<Item = BlockPos> {
    let (min, size): (_, IVec3) = (bricks.min(), bricks.size() * 4);
    (0..size.element_product()).map(move |cell| {
        let at = IVec3::new(
            cell % size.x,
            cell / size.x % size.y,
            cell / size.x / size.y,
        );
        min + at
    })
}

/// @agent claude-opus-5-6
fn check(flood: &Flood, levels: &Levels) {
    let all: Vec<_> = cells(&flood.open).collect();
    let index = |pos: BlockPos| {
        let at: IVec3 = pos - flood.open.min();
        let size: IVec3 = flood.open.size() * 4;
        ((at.z * size.y + at.y) * size.x + at.x) as usize
    };
    let mut steps = vec![None; all.len()];
    let mut queue = VecDeque::new();
    for pos in &all {
        if flood.goals.nearest.contains(*pos) && flood.open.contains(*pos) {
            steps[index(*pos)] = Some(0);
            queue.push_back(*pos);
        }
    }
    while let Some(pos) = queue.pop_front() {
        let next = steps[index(pos)].map(|step: u32| step + 1);
        for beside in SIDES.map(|side| pos + side) {
            if flood.open.contains(beside) && steps[index(beside)].is_none() {
                steps[index(beside)] = next;
                queue.push_back(beside);
            }
        }
    }
    let end = flood.until.and_then(|until| steps[index(until)]);
    let last = steps.iter().flatten().max().copied().unwrap_or(0);
    let count = end.unwrap_or(last).min(last).next_multiple_of(4);
    assert_eq!(levels.count(), count);
    for pos in all {
        let step = steps[index(pos)];
        let expected = step.filter(|step| *step <= count);
        assert_eq!(levels.at(pos), expected, "{pos}");
        let Some(step) = step else { continue };
        for side in SIDES {
            if let Some(beside) = flood
                .open
                .contains(pos + side)
                .then(|| steps[index(pos + side)])
                .flatten()
            {
                let along = levels.along(step.min(count + 1), pos, side);
                assert_eq!(along, beside.min(count + 1), "{pos} {side}");
            }
        }
    }
}

#[test]
fn counts_the_steps_to_a_goal() {
    let mut random = Rng::with_seed(1);
    let mut cpu = Cpu::default();
    for _ in 0..300 {
        let flood = random_flood(&mut random);
        let levels = cpu.fill(&flood).expect("nothing cancels it");
        check(&flood, &levels);
    }
}

#[test]
fn counts_the_steps_behind_each_goal() {
    let mut random = Rng::with_seed(2);
    let mut cpu = Cpu::default();
    for _ in 0..200 {
        let (mut flood, behind) = random_late_flood(&mut random);
        flood.until = None;
        let all: Vec<_> = cells(&flood.open).collect();
        let open = Arc::clone(&flood.open);
        let mut steps: HashMap<BlockPos, u32> = HashMap::new();
        let goals = behind
            .iter()
            .map(|(pos, level)| Reverse((*level, pos.to_array())));
        let mut queue: BinaryHeap<_> = goals.collect();
        while let Some(Reverse((level, pos))) = queue.pop() {
            let pos = BlockPos::from_array(pos);
            if steps.contains_key(&pos) {
                continue;
            }
            steps.insert(pos, level);
            let beside = SIDES.map(|side| pos + side).into_iter();
            let beside = beside.filter(|beside| open.contains(*beside));
            queue.extend(beside.map(|beside| Reverse((level + 1, beside.to_array()))));
        }
        let levels = cpu.fill(&flood).expect("nothing cancels it");
        for pos in all {
            let found = levels.way(pos).map(|way| {
                let end = way[way.len() - 1];
                way.len() as u32 - 1 + behind[&end]
            });
            assert_eq!(found, steps.get(&pos).copied(), "{pos}");
        }
    }
}
