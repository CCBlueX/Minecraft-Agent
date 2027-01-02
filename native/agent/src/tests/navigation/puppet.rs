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

use crate::math::{Aabb, BlockPos, DVec3, block_pos, wrap_degrees};
use crate::navigation::{Body, Ending, Event, Hit, LookPurpose, Navigator, Rotation, Turning};
use crate::pathfinder::route::Blocks;
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::Abilities;
use crate::simulation::{Input, Motion, Player};
use crate::testing::{AIR, STONE, world};
use crate::world::{BlockKind, Mechanics, World};
use std::sync::Arc;

/// @agent claude-opus-5-6
pub struct Puppet {
    world: World,
    terrain: Arc<Terrain>,
    abilities: Abilities,
    player: Player,
    motion: Motion,
    input: Input,
    pub turning: Turning,
    pub drafts: bool,
    pub slip: f32,
    view: Rotation,
    aimed: bool,
    destroying: Option<(BlockPos, u32)>,
    is_changed: bool,
    trampled: usize,
    refused: usize,
    pub placed: Vec<usize>,
    ticks: usize,
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Debug, PartialEq)]
pub struct Walked {
    pub ticks: usize,
    pub ending: Ending,
    pub pos: BlockPos,
    pub trampled: usize,
    pub refused: usize,
    pub max_away_ticks: usize,
}

const MIN: BlockPos = BlockPos::new(-32, 0, -32);
const MAX: BlockPos = BlockPos::new(95, 63, 95);

impl Puppet {
    pub fn new(feet: BlockPos, abilities: Abilities, state_at: impl Fn(BlockPos) -> u16) -> Self {
        Self::playing(Mechanics::V26_3, feet, abilities, state_at)
    }

    pub fn playing(
        mechanics: Mechanics,
        feet: BlockPos,
        abilities: Abilities,
        state_at: impl Fn(BlockPos) -> u16,
    ) -> Self {
        let world = world(mechanics, MIN, MAX, state_at);
        let terrain = Terrain::new(
            world.region(MIN, MAX),
            Arc::new(Rules::vanilla(world.registry())),
            abilities.passage(),
        );
        Self {
            world,
            terrain: Arc::new(terrain),
            player: Player::standing_at(feet.as_dvec3() + DVec3::new(0.5, 0.0, 0.5)),
            motion: Motion::new(mechanics, abilities.traits.clone()),
            abilities,
            input: Input::default(),
            turning: Turning::Instant,
            drafts: false,
            slip: 0.0,
            view: Rotation::default(),
            aimed: false,
            destroying: None,
            is_changed: false,
            trampled: 0,
            refused: 0,
            placed: Vec::new(),
            ticks: 0,
        }
    }

    /// @agent gemini-4-neon
    pub fn reset(&mut self, pos: DVec3) {
        self.player = Player::standing_at(pos);
        self.input = Input::default();
        self.view = Rotation::default();
        self.aimed = false;
        self.trampled = 0;
        self.refused = 0;
    }

    pub fn knows_from(mut self, y: i32) -> Self {
        let region = self.world.region(MIN.with_y(y), MAX);
        self.terrain = Arc::new(self.terrain.update(region));
        self
    }

    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    pub fn walk(&mut self, to: BlockPos, max_ticks: usize) -> Walked {
        let mut navigator = Navigator::default();
        navigator.walk_to(Arc::new(Blocks(vec![to])));
        let mut samples: Vec<(DVec3, f32, bool)> = Vec::new();
        for ticks in 0..max_ticks {
            let (player, abilities) = (self.player, self.abilities.clone());
            let terrain = Arc::clone(&self.terrain);
            if let Some(search) = navigator.next_search(&player, &terrain, || abilities) {
                navigator.accept(search.run(), &terrain);
            }
            self.aimed = false;
            navigator.tick(self, &terrain);
            if self.drafts
                && let Some(draft) = navigator.draft(self)
            {
                draft.run();
            }
            let pos = self.player.pos;
            let yaw = self.view.y_rot;
            let aimed = self.aimed;
            self.tick();
            samples.push((pos, yaw, aimed));
            if let Some(Event::Ended(ending)) = navigator.take_events().pop() {
                return Walked {
                    ticks,
                    ending,
                    pos: block_pos(self.player.pos),
                    trampled: self.trampled,
                    refused: self.refused,
                    max_away_ticks: max_away_ticks(&samples),
                };
            }
        }
        panic!("still at {} after {max_ticks} ticks", self.player.pos);
    }

    /// @agent claude-opus-5-6
    fn tick(&mut self) {
        self.ticks += 1;
        if self.is_changed {
            self.is_changed = false;
            self.terrain = Arc::new(self.terrain.update(self.world.region(MIN, MAX)));
        }
        let region = self.terrain.region();
        let before = self.player;
        self.slip = -self.slip;
        self.input.y_rot += self.slip;
        self.player.tick(region, &self.motion, &self.input);
        if before.is_refused(self.player.pos, &self.input, region, &self.motion) {
            self.refused += 1;
        }
        let fallen = before.fall_distance + before.pos.y - self.player.pos.y;
        let below = region.block(block_pos(self.player.pos - DVec3::Y * 0.2));
        if self.player.on_ground && fallen > 0.5 && below.is(BlockKind::Farmland) {
            self.trampled += 1;
        }
    }

    fn set_block(&mut self, pos: BlockPos, state: u16) {
        let block = self.world.set_block(pos, state, None);
        block.expect("the block is inside the world");
        self.is_changed = true;
    }
}

impl Body for Puppet {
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

    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    fn look(&mut self, rotation: Rotation, purpose: LookPurpose) {
        self.aimed = purpose == LookPurpose::Aim;
        self.view = match self.turning {
            Turning::Instant => rotation,
            Turning::Paced(pace) => pace.turn(self.view, rotation),
        };
    }

    fn press(&mut self, input: &Input) {
        self.input = *input;
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, hit: &Hit) {
        let ticks = match self.destroying {
            Some((pos, ticks)) if pos == hit.pos => ticks + 1,
            _ => 0,
        };
        self.destroying = Some((hit.pos, ticks));
        if ticks == 10 {
            self.set_block(hit.pos, AIR);
        }
    }

    fn stop_destroying(&mut self) {
        self.destroying = None;
    }

    fn hold_block(&mut self) -> bool {
        self.abilities.placeable_blocks > 0
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        let pos = hit.pos + hit.side.step();
        let cell = Aabb::BLOCK.moved(pos.as_dvec3());
        assert!(!self.player.bounds(&self.motion).intersects(&cell));
        self.abilities.placeable_blocks -= 1;
        self.set_block(pos, STONE);
        self.placed.push(self.ticks);
        true
    }
}

/// @agent gemini-4-neon
fn max_away_ticks(samples: &[(DVec3, f32, bool)]) -> usize {
    let mut aligned = false;
    let mut streak = 0;
    let mut worst = 0;
    for (index, &(pos, yaw, aimed)) in samples.iter().enumerate() {
        if aimed {
            aligned = false;
            streak = 0;
            continue;
        }
        let target = samples[index + 1..]
            .iter()
            .find(|(next, _, _)| (*next - pos).with_y(0.0).length_squared() >= 4.0)
            .map(|(next, _, _)| *next);
        let Some(target) = target else {
            streak = 0;
            continue;
        };
        let moving = Rotation::towards(pos, target).y_rot;
        let off = wrap_degrees(yaw - moving).abs();
        if off <= 90.0 {
            aligned = true;
            streak = 0;
        } else if aligned {
            streak += 1;
            worst = worst.max(streak);
        }
    }
    worst
}
