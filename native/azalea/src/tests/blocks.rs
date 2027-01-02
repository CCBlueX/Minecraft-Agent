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

use crate::blocks::{Blocks, registry};
use crate::body::stacks::Context;
use crate::body::{DestroySpeed, Enchantments};
use crate::motion::AttributeValues;
use azalea::block;
use azalea::entity::ActiveEffects;
use azalea::registry::Registry;
use azalea::registry::builtin::{BlockKind, ItemKind};
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::key::TagKey;
use azalea::registry::holder::tags::untyped::elements::UntypedTagElements;
use azalea::registry::holder::tags::{TagContents, Tags};
use azalea::registry::item::ItemStack;
use azalea::registry::tags::blocks as tags;
use minecraft_agent::simulation::Player;
use minecraft_agent::world::{self, Block, BlockState, VoxelShape};
use rstest::rstest;
use std::path::Path;
use std::sync::Arc;
use std::{env, fs};

const OTHER_GRIDS: [&str; 4] = ["piston_head", "anvil", "chipped_anvil", "damaged_anvil"];

/// @agent claude-opus-5-6
pub(super) fn tagged(rows: &[(&TagKey<BlockKind>, BlockKind)]) -> TagContents {
    let rows = rows.iter().map(|(tag, block)| {
        let elements = UntypedTagElements::new_from_typed(vec![*block]);
        ((*tag).erase_type().clone(), elements)
    });
    let mut contents = VANILLA_TAGS.clone();
    contents.extend(TagContents::new(vec![(
        BlockKind::NAME,
        Tags::new(rows.collect()),
    )]));
    contents
}

/// @agent claude-opus-5-6
#[test]
fn the_same_tags_share_their_blocks() {
    let vanilla = Blocks::new(&VANILLA_TAGS);
    assert!(Arc::ptr_eq(&vanilla.registry, registry()));
    let sent = tagged(&[(tags::MINEABLE_PICKAXE, BlockKind::OakLog)]);
    let [one, other] = [&sent, &sent.clone()].map(Blocks::new);
    assert!(Arc::ptr_eq(&one.tags, &other.tags));
    assert!(Arc::ptr_eq(&one.registry, registry()));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(tags::CLIMBABLE, world::BlockKind::Climbable)]
#[case(tags::TURNS_INTO_FARMLAND, world::BlockKind::TurnsIntoFarmland)]
#[case(tags::SUPPORTS_CROPS, world::BlockKind::SupportsCrops)]
#[case(tags::SUPPORTS_NETHER_WART, world::BlockKind::SupportsNetherWart)]
#[case(tags::FENCES, world::BlockKind::Fence)]
#[case(tags::WALLS, world::BlockKind::Wall)]
#[case(tags::OVERWORLD_NATURAL_LOGS, world::BlockKind::NaturalLog)]
#[case(tags::WARPED_STEMS, world::BlockKind::NaturalLog)]
#[case(tags::LEAVES, world::BlockKind::Leaves)]
#[case(tags::WART_BLOCKS, world::BlockKind::Leaves)]
fn the_server_says_what_a_block_is(
    #[case] tag: &TagKey<BlockKind>,
    #[case] kind: world::BlockKind,
) {
    let blocks = Blocks::new(&tagged(&[(tag, BlockKind::Torch)]));
    let torch = u32::from(block::BlockState::from(BlockKind::Torch)) as u16;
    let states = |registry: &world::Registry| {
        (0..registry.states().len() as u16)
            .filter(|state| registry.block(*state).is(kind))
            .collect::<Vec<u16>>()
    };
    let (vanilla, tagged) = (states(registry()), states(&blocks.registry));
    assert!(!vanilla.is_empty() && !vanilla.contains(&torch) && tagged.contains(&torch));
    assert_eq!(tagged.len(), vanilla.len() + 1);
}

/// @agent claude-opus-5-6
#[test]
fn the_server_says_what_a_tool_is_for() {
    let sent = Blocks::new(&tagged(&[(tags::MINEABLE_PICKAXE, BlockKind::OakLog)]));
    let log = u32::from(block::BlockState::from(BlockKind::OakLog)) as u16;
    let pickaxe = ItemStack::from(ItemKind::DiamondPickaxe);
    let ticks = [Blocks::default(), sent].map(|blocks| {
        let player = Player::default();
        let speed = DestroySpeed::new(
            &AttributeValues::default(),
            &ActiveEffects::default(),
            &pickaxe,
            &player,
            &Context::new(&Enchantments::default(), &blocks, None),
        );
        speed.ticks(&pickaxe, log)
    });
    assert_eq!(ticks, [60.0, 8.0]);
}

/// @agent claude-opus-5-6
#[test]
fn the_blocks_are_those_of_the_game() {
    let registry = registry();
    let mut states = vec![Vec::new(); registry.blocks().len()];
    let mut names = vec![""; registry.blocks().len()];
    for (id, state) in registry.states().iter().enumerate() {
        states[usize::from(state.block)].push(text(state));
        let azalea = block::BlockState::try_from(id as u32).expect("the registry has its states");
        names[usize::from(state.block)] = azalea.to_trait().id();
    }
    let blocks: Vec<String> = registry
        .blocks()
        .iter()
        .zip(&states)
        .zip(names)
        .map(|((block, states), name)| format!("{name} {} {:016x}", factors(block), digest(states)))
        .collect();
    if let Ok(folder) = env::var("BLOCK_RECORDS") {
        let folder = Path::new(&folder);
        fs::write(folder.join("blocks.txt"), blocks.join("\n") + "\n").expect("a folder");
        fs::write(folder.join("states.txt"), states.concat().join("\n") + "\n").expect("a folder");
    }
    let game: Vec<&str> = include_str!("../../testdata/blocks.txt").lines().collect();
    assert_eq!(game.len(), blocks.len());
    let other: Vec<&str> = blocks
        .iter()
        .zip(game)
        .filter(|(block, game)| block != game)
        .filter_map(|(block, _)| block.split(' ').next())
        .collect();
    assert_eq!(other, OTHER_GRIDS);
}

/// @agent claude-opus-5-6
fn factors(block: &Block) -> String {
    format!(
        "{:x} {:x} {:x} {:x} {:x} {:x}",
        block.kinds.0,
        block.friction.to_bits(),
        block.speed_factor.to_bits(),
        block.jump_factor.to_bits(),
        block.bounce_restitution.to_bits(),
        block.fall_distance_reduction.to_bits(),
    )
}

/// @agent claude-opus-5-6
fn text(state: &BlockState) -> String {
    let facing = state
        .facing
        .map_or("-".to_owned(), |facing| (facing as u8).to_string());
    format!(
        "{} {:x} {}:{}:{} {:x} {facing} {:x} {} {}",
        state.toggled,
        state.flags.0,
        state.fluid.fluid as u8,
        state.fluid.amount,
        state.fluid.is_source,
        state.sturdy_faces,
        state.destroy_speed.to_bits(),
        shape(registry().shape(state.collision_shape)),
        shape(registry().shape(state.outline_shape)),
    )
}

/// @agent claude-opus-5-6
fn shape(shape: &VoxelShape) -> String {
    let coords = [0, 1, 2].map(|axis| {
        let edges = shape
            .coords(axis)
            .iter()
            .map(|at| format!("{:x}", at.to_bits()));
        edges.collect::<Vec<_>>().join(",")
    });
    let full: String = shape
        .full()
        .iter()
        .map(|full| if *full { '1' } else { '0' })
        .collect();
    format!("{}/{full}", coords.join("/"))
}

/// @agent claude-opus-5-6
fn digest(lines: &[String]) -> u64 {
    lines
        .join("\n")
        .bytes()
        .fold(0xcbf2_9ce4_8422_2325, |hash, byte| {
            (hash ^ u64::from(byte)).wrapping_mul(0x100_0000_01b3)
        })
}
