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

use crate::testing::{AIR, COBWEB, FENCE, ICE, LADDER, POWDER_SNOW, STONE, WATER, registry};
use crate::world::{
    Block, BlockFlag, BlockFlags, BlockState, Mechanics, Registry, RegistryError, VoxelShape, bits,
};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(AIR, 0)]
#[case(STONE, bits::FULL)]
#[case(FENCE, bits::SHAPED | bits::SURFACE)]
#[case(ICE, bits::FULL | bits::SURFACE)]
#[case(COBWEB, bits::INSIDE)]
#[case(LADDER, bits::SHAPED | bits::CLIMBABLE)]
#[case(POWDER_SNOW, bits::SHAPED | bits::INSIDE)]
#[case(WATER, bits::FLUID)]
fn sorts_states_into_bits(#[case] state: u16, #[case] expected: u8) {
    assert_eq!(registry(Mechanics::V26_4_1).bits(state), expected);
}

/// @agent claude-opus-5-6
#[test]
fn refuses_tables_with_holes() {
    let air = BlockState {
        flags: BlockFlags::of(&[BlockFlag::Air]),
        ..BlockState::default()
    };
    let build = |states: Vec<BlockState>| {
        Registry::new(
            Mechanics::V1_8,
            vec![Block::default()],
            states,
            vec![VoxelShape::empty()],
        )
    };
    assert!(build(vec![air]).is_ok());
    assert_eq!(build(Vec::new()).unwrap_err(), RegistryError::NoAir);
    let dangling = BlockState { block: 7, ..air };
    assert_eq!(
        build(vec![air, dangling]).unwrap_err(),
        RegistryError::Dangling {
            state: 1,
            what: "block",
            id: 7
        }
    );
}
