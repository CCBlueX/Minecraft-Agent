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

use super::Player;
use super::player::Tick;
use crate::math::{BlockPos, block_pos, floor};
use crate::world::{Block, BlockFlag, BlockKind, BlockKinds};

const TALL: BlockKinds = BlockKinds::of(&[BlockKind::Wall, BlockKind::FenceGate]);

impl Player {
    fn on_pos(&self, tick: &Tick, offset: f32) -> BlockPos {
        let below = floor(self.pos.y - f64::from(offset));
        let Some(support) = self.support else {
            return BlockPos::new(floor(self.pos.x), below, floor(self.pos.z));
        };
        let block = tick.region.block(support);
        let is_tall = block.kinds.contains_any(TALL) || offset <= 0.5 && block.is(BlockKind::Fence);
        if is_tall {
            support
        } else {
            BlockPos::new(support.x, below, support.z)
        }
    }

    pub(super) fn movement_pos(&self, tick: &Tick) -> BlockPos {
        self.on_pos(tick, 0.500001)
    }

    pub(super) fn movement_block<'a>(&self, tick: &Tick<'a>) -> &'a Block {
        tick.region.block(self.movement_pos(tick))
    }

    pub(super) fn effect_block<'a>(&self, tick: &Tick<'a>) -> &'a Block {
        tick.region.block(self.on_pos(tick, 0.2))
    }

    pub(super) fn feet_block<'a>(&self, tick: &Tick<'a>) -> &'a Block {
        tick.region.block(block_pos(self.pos))
    }

    pub(super) fn is_on_climbable(&self, tick: &Tick) -> bool {
        if self.is_flying {
            return false;
        }
        let pos = block_pos(self.pos);
        let block = tick.region.block(pos);
        if block.is(BlockKind::Climbable) {
            return true;
        }
        let state = tick.region.block_state(pos);
        let below = pos - BlockPos::Y;
        block.is(BlockKind::Trapdoor)
            && state.is(BlockFlag::Open)
            && tick.region.block(below).is(BlockKind::Ladder)
            && tick.region.block_state(below).facing == state.facing
    }

    pub(super) fn jump_power(&self, tick: &Tick) -> f32 {
        let traits = tick.motion.traits();
        traits.jump_strength * 1.0 * self.jump_factor(tick) + traits.jump_boost
    }

    fn jump_factor(&self, tick: &Tick) -> f32 {
        let here = self.feet_block(tick).jump_factor;
        if here == 1.0 {
            self.movement_block(tick).jump_factor
        } else {
            here
        }
    }

    pub(super) fn speed_factor(&self, tick: &Tick) -> f32 {
        if self.is_flying || self.is_fall_flying {
            return 1.0;
        }
        let here = self.feet_block(tick);
        let is_water = here.is(BlockKind::Water) || here.is(BlockKind::BubbleColumn);
        let factor = if here.speed_factor == 1.0 && !is_water {
            self.movement_block(tick).speed_factor
        } else {
            here.speed_factor
        };
        factor + tick.motion.traits().movement_efficiency * (1.0 - factor)
    }
}
