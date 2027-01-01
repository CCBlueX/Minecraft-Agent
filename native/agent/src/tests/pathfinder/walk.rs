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

use crate::pathfinder::route::Outcome;
use crate::pathfinder::walk::Field;
use crate::testing::{Record, read_records};
use rstest::rstest;

const SPRINT: f64 = 20.0 / 5.612;

fn check(record: &Record) {
    let name = &record.name;
    let goal = record.goal();
    let cost_to = |cost: f64, end| cost + goal.remaining(end) * SPRINT;
    match record.search().run() {
        Outcome::Found(route) if route.can_reach => {
            let end = route.steps.last().map(|step| step.to);
            let cost = cost_to(route.cost(), end.expect("a found route has steps"));
            if record.result == "found" {
                let expected = cost_to(record.cost, record.end);
                assert!(cost <= expected + 1.0E-6, "{name}: {cost} > {expected}");
            }
            for step in route.steps.windows(2) {
                assert_eq!(step[0].to, step[1].from, "{name}");
            }
        }
        Outcome::Found(route) => {
            assert_eq!(record.result, "partial", "{name}");
            let end = route.steps.last().map(|step| goal.distance(step.to));
            let expected = goal.distance(record.end);
            assert!(end.is_some_and(|end| end <= expected + 1.0E-6), "{name}");
        }
        Outcome::AlreadyThere => assert_eq!(record.result, "there", "{name}"),
        Outcome::Failed(failure) => {
            assert_eq!(record.result, "no_path", "{name}: {failure}");
        }
    }
}

#[rstest]
#[case::tests(include_str!("../../../testdata/walk-tests.txt"))]
#[case::random(include_str!("../../../testdata/walk-random.txt"))]
#[case::jumps(include_str!("../../../testdata/walk-jumps.txt"))]
fn is_never_dearer_than_kotlin(#[case] text: &str) {
    for record in read_records(text) {
        check(&record);
    }
}

#[rstest]
#[case::tests(include_str!("../../../testdata/walk-tests.txt"))]
#[case::random(include_str!("../../../testdata/walk-random.txt"))]
fn field_never_exceeds_the_cost_left(#[case] text: &str) {
    let mut checked = 0;
    for record in read_records(text) {
        let Outcome::Found(route) = record.search().run() else {
            continue;
        };
        let goal = record.goal();
        let starts: Vec<_> = route.steps.iter().map(|step| step.from).collect();
        let field = Field::new(&record.terrain, &record.abilities, &*goal, &starts);
        let Some(field) = field.filter(|_| route.can_reach) else {
            continue;
        };
        let mut left = 0.0;
        for step in route.steps.iter().rev() {
            left += step.cost;
            let bound = field.cost(step.from);
            assert!(bound <= left + 1.0E-6, "{}: {bound} > {left}", record.name);
            checked += 1;
        }
    }
    assert!(checked > 300, "{checked} steps");
}

#[test]
fn allocates_nothing_per_node() {
    let (mut visited, mut allocations) = (0, 0);
    for record in read_records(include_str!("../../../testdata/walk-random.txt")) {
        let mut first = record.search();
        first.advance(u32::MAX);
        let counted = allocation_counter::measure(|| {
            let mut search = record.search();
            search.advance(u32::MAX);
            visited += u64::from(search.visited());
        });
        allocations += counted.count_total;
    }
    assert!(
        allocations * 4 < visited,
        "{allocations} for {visited} nodes"
    );
}
