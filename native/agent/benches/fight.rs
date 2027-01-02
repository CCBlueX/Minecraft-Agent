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

use divan::{AllocProfiler, Bencher};
use fastrand::Rng;
use minecraft_agent::simulation::Shot;
use minecraft_agent::skills::Body;
use minecraft_agent::skills::shoot::{AimControl, Clearance};
use minecraft_agent::testing::arena::{Arena, Fighter, Scenario};

#[global_allocator]
static ALLOCATOR: AllocProfiler = AllocProfiler::system();

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
fn in_a_fight(name: &str, random: &mut Rng) -> Arena {
    let scenario = Scenario::named(name).expect("the scenario exists");
    loop {
        let mut arena = Arena::new(scenario, random.u64(..));
        for _ in 0..random.u32(15..120) {
            arena.step();
        }
        if !arena.is_over() {
            return arena;
        }
    }
}

/// @agent claude-opus-5-6
#[divan::bench(
    sample_count = 400,
    sample_size = 1,
    args = ["sword_1v1", "uhc_1v1", "crystal_1v1", "bridge_1v1", "sword_1v3", "blocks_1v2_island"]
)]
fn tick(bencher: Bencher, name: &str) {
    let mut random = Rng::with_seed(5);
    bencher
        .with_inputs(|| in_a_fight(name, &mut random))
        .bench_local_refs(|arena| {
            arena.agents()[0].tick(arena.terrain(), |_, search| Some(search.run()))
        });
}

/// @agent claude-opus-5-6
#[divan::bench(
    sample_count = 400,
    sample_size = 1,
    args = ["sword_1v1", "sword_1v3", "blocks_1v2_island"]
)]
fn aim(bencher: Bencher, name: &str) {
    let mut random = Rng::with_seed(5);
    let watched = || {
        let mut arena = in_a_fight(name, &mut random);
        let mut aim_control = AimControl::default();
        for _ in 0..20 {
            arena.step();
            let region = arena.terrain().region();
            arena.agents()[0].body(|body: &mut Fighter| aim_control.tick(body, region));
        }
        (arena, aim_control)
    };
    bencher
        .with_inputs(watched)
        .bench_local_refs(|(arena, aim_control)| {
            let region = arena.terrain().region();
            arena.agents()[0].body(|body: &mut Fighter| {
                aim_control.tick(body, region);
                let target = body.entities().first()?.id;
                aim_control.aim_at(body, region, target, Shot::CROSSBOW, Clearance::Any)
            })
        });
}
