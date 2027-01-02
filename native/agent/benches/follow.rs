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
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::navigation::{
    Body, Follower, Hit, LookPurpose, Pace, Rotation, Status, Turning,
};
use minecraft_agent::pathfinder::route::{Blocks, Limits, Outcome};
use minecraft_agent::pathfinder::terrain::{Rules, Terrain};
use minecraft_agent::pathfinder::walk::{Abilities, Search};
use minecraft_agent::simulation::{Input, Motion, Player};
use minecraft_agent::testing::{AIR, STONE, world};
use minecraft_agent::world::Mechanics;
use std::sync::Arc;

#[global_allocator]
static ALLOCATOR: AllocProfiler = AllocProfiler::system();

const MIN: BlockPos = BlockPos::new(-32, 0, -32);
const MAX: BlockPos = BlockPos::new(63, 31, 63);

/// @agent claude-opus-5-6
struct Walker {
    player: Player,
    motion: Motion,
    input: Input,
    view: Rotation,
    turning: Turning,
}

impl Body for Walker {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.view
    }

    fn turning(&self) -> Turning {
        self.turning
    }

    fn reach(&self) -> f64 {
        4.5
    }

    fn look(&mut self, rotation: Rotation, _: LookPurpose) {
        self.view = match self.turning {
            Turning::Instant => rotation,
            Turning::Paced(pace) => pace.turn(self.view, rotation),
        };
    }

    fn press(&mut self, input: &Input) {
        self.input = *input;
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, _: &Hit) {}

    fn stop_destroying(&mut self) {}

    fn hold_block(&mut self) -> bool {
        false
    }

    fn use_item_on(&mut self, _: &Hit) -> bool {
        false
    }
}

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
fn walls(BlockPos { x, y, z }: BlockPos) -> u16 {
    let is_wall = (z % 12 == 6 && x < 5 || z % 12 == 0 && z > 0 && x > -5) && y < 13;
    if y < 10 || is_wall { STONE } else { AIR }
}

#[divan::bench(args = [0.0, 40.0])]
fn walk_around_walls(bencher: Bencher, pace: f32) {
    let abilities = Arc::new(Abilities::default());
    let world = world(Mechanics::V26_3, MIN, MAX, walls);
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let region = world.region(MIN, MAX);
    let terrain = Arc::new(Terrain::new(region, rules, abilities.passage()));
    let (start, goal) = (DVec3::new(0.5, 10.0, 0.5), BlockPos::new(0, 10, 50));
    let search = Search::new(
        Arc::clone(&terrain),
        Arc::clone(&abilities),
        start,
        Arc::new(Blocks(vec![goal])),
        Limits::default(),
    );
    let Outcome::Found(route) = search.run() else {
        panic!("there is no way");
    };
    let turning = if pace > 0.0 {
        Turning::Paced(Pace::linear(pace))
    } else {
        Turning::Instant
    };
    let walk = || {
        let mut walker = Walker {
            player: Player::standing_at(start),
            motion: Motion::new(Mechanics::V26_3, abilities.traits.clone()),
            input: Input::default(),
            view: Rotation::default(),
            turning,
        };
        let mut follower =
            Follower::new(route.clone(), Arc::clone(&abilities), Arc::clone(&terrain));
        let mut ticks = 0u32;
        while follower.tick(&mut walker, &terrain, true) != Status::Arrived {
            walker
                .player
                .tick(terrain.region(), &walker.motion, &walker.input);
            ticks += 1;
            assert!(ticks < 2000, "still at {}", walker.player.pos);
        }
        ticks
    };
    println!("{} ticks", walk());
    bencher.bench_local(walk);
}
