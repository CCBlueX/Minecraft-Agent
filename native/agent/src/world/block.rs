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

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum BlockKind {
    Door,
    Trapdoor,
    Fence,
    FenceGate,
    Wall,
    Ladder,
    Stairs,
    Bed,
    Falling,
    Fire,
    Farmland,
    Slime,
    EntityBlock,
    OpensByHand,
    Interactive,
    Chest,
    Lever,
    Button,
    PressurePlate,
    Crop,
    NetherWart,
    Cocoa,
    SweetBerryBush,
    SugarCane,
    Cactus,
    Bamboo,
    KelpPlant,
    Stem,
    AttachedStem,
    Water,
    Ice,
    Cobweb,
    Honey,
    PowderSnow,
    Scaffolding,
    BubbleColumn,
    Climbable,
    SuppressesBounce,
    BlocksFluidFlow,
    ResetsFallDistance,
    SoulSand,
    Magma,
    Campfire,
    WitherRose,
    TurnsIntoFarmland,
    SupportsCrops,
    SupportsNetherWart,
    NaturalLog,
    Leaves,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct BlockKinds(pub u64);

impl BlockKinds {
    pub const fn of(kinds: &[BlockKind]) -> Self {
        let mut all = 0;
        let mut index = 0;
        while index < kinds.len() {
            all |= 1 << kinds[index] as u64;
            index += 1;
        }
        Self(all)
    }

    #[inline(always)]
    pub const fn contains(self, kind: BlockKind) -> bool {
        self.0 & 1 << kind as u64 != 0
    }

    #[inline(always)]
    pub const fn contains_any(self, kinds: Self) -> bool {
        self.0 & kinds.0 != 0
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Block {
    pub friction: f32,
    pub speed_factor: f32,
    pub jump_factor: f32,
    pub bounce_restitution: f32,
    pub fall_distance_reduction: f32,
    pub kinds: BlockKinds,
}

impl Block {
    #[inline(always)]
    pub fn is(&self, kind: BlockKind) -> bool {
        self.kinds.contains(kind)
    }
}

impl Default for Block {
    fn default() -> Self {
        Self {
            friction: 0.6,
            speed_factor: 1.0,
            jump_factor: 1.0,
            bounce_restitution: 0.0,
            fall_distance_reduction: 0.0,
            kinds: BlockKinds::default(),
        }
    }
}
