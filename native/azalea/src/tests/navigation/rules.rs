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

use crate::blocks::{self, registry};
use crate::tests::blocks::tagged;
use crate::{RuleTable, SharedRules};
use azalea::block::BlockState;
use azalea::registry::builtin::BlockKind;
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::TagContents;
use azalea::registry::tags::blocks as tags;
use minecraft_agent::math::{BlockPos, DVec3, IVec3};
use minecraft_agent::pathfinder::route::{Blocks, Limits, Outcome};
use minecraft_agent::pathfinder::terrain::{Area, BlockRule, Passage, Terrain};
use minecraft_agent::pathfinder::walk::{Abilities, Route, Search};
use minecraft_agent::world::{Palette, SectionPos, World};
use rstest::rstest;
use std::sync::Arc;

const KEEP_OUT: BlockRule = BlockRule {
    can_enter: false,
    can_break: true,
    can_replace: true,
    cost: 0.0,
};

/// @agent claude-opus-5-6
fn route(table: &RuleTable, abilities: Abilities) -> Route {
    let id = |kind: BlockKind| u32::from(BlockState::from(kind)) as u16;
    let mut world = World::new(Arc::clone(registry()), 0, 32);
    for index in 0..8 {
        let pos = SectionPos::new(index % 2, index / 4, index / 2 % 2);
        let kind = [BlockKind::Stone, BlockKind::Air][pos.y as usize];
        world
            .put_section(pos, &Palette::Uniform(id(kind)), Vec::new())
            .expect("a known state");
    }
    for cell in 0..96 {
        let pos = BlockPos::new(cell % 32, 16 + cell / 32, 20);
        let kind = [BlockKind::Chest, BlockKind::Dirt][usize::from(pos.x > 6)];
        world.set_block(pos, id(kind), None).expect("a known state");
    }
    let region = world.region(IVec3::ZERO, IVec3::splat(31));
    let rules = SharedRules::new(table);
    let terrain = Terrain::new(region, rules.on(registry()), Passage::default());
    let goal = Arc::new(Blocks(vec![BlockPos::new(3, 16, 28)]));
    let start = BlockPos::new(3, 16, 2).as_dvec3() + 0.5;
    let search = Search::new(
        Arc::new(terrain),
        Arc::new(abilities),
        start,
        goal,
        Limits::default(),
    );
    match search.run() {
        Outcome::Found(route) => route,
        other => panic!("{other:?}"),
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&VANILLA_TAGS, false)]
#[case(&tagged(&[(tags::CLIMBABLE, BlockKind::Torch)]), true)]
fn what_the_server_tags_is_climbed(#[case] sent: &TagContents, #[case] is_climbed: bool) {
    let id = |kind: BlockKind| u32::from(BlockState::from(kind)) as u16;
    let registry = blocks::Blocks::new(sent).registry;
    let mut world = World::new(Arc::clone(&registry), 0, 32);
    for (y, kind) in [(0, BlockKind::Stone), (1, BlockKind::Air)] {
        let palette = Palette::Uniform(id(kind));
        world
            .put_section(SectionPos::new(0, y, 0), &palette, Vec::new())
            .expect("a known state");
    }
    for cell in 0..16 * 9 * 4 {
        let pos = BlockPos::new(cell % 16, 16 + cell / 144, 7 + cell / 16 % 9);
        world
            .set_block(pos, id(BlockKind::Stone), None)
            .expect("a known state");
    }
    for y in 16..20 {
        let pos = BlockPos::new(3, y, 6);
        world
            .set_block(pos, id(BlockKind::Torch), None)
            .expect("a known state");
    }
    let rules = SharedRules::default().on(&registry);
    let region = world.region(IVec3::ZERO, IVec3::new(15, 31, 15));
    let search = Search::new(
        Arc::new(Terrain::new(region, rules, Passage::default())),
        Arc::new(Abilities::default()),
        DVec3::new(3.5, 16.0, 2.5),
        Arc::new(Blocks(vec![BlockPos::new(3, 20, 10)])),
        Limits::default(),
    );
    let can_reach = matches!(search.run(), Outcome::Found(route) if route.can_reach);
    assert_eq!(can_reach, is_climbed);
}

/// @agent claude-opus-5-6
fn breaking() -> Abilities {
    Abilities {
        break_ticks: Some(vec![10.0; registry().states().len()].into()),
        ..Abilities::default()
    }
}

/// @agent claude-opus-5-6
#[test]
fn keeps_what_the_server_protects() {
    let free = route(&RuleTable::default(), breaking());
    assert!(breaks(&free).any(|pos| pos.x <= 6), "{free:?}");
    let keep = BlockRule {
        can_break: false,
        ..BlockRule::default()
    };
    let table = RuleTable {
        blocks: vec![(BlockKind::Chest, keep)],
        ..RuleTable::default()
    };
    let careful = route(&table, breaking());
    assert!(breaks(&careful).count() > 0);
    assert!(breaks(&careful).all(|pos| pos.x > 6), "{careful:?}");
}

/// @agent claude-opus-5-6
fn breaks(route: &Route) -> impl Iterator<Item = BlockPos> + '_ {
    route.steps.iter().flat_map(|step| step.breaks.clone())
}

/// @agent claude-opus-5-6
#[test]
fn stays_out_of_areas() {
    let area = Area {
        min: BlockPos::new(0, 0, 8),
        max: BlockPos::new(20, 31, 10),
        rule: KEEP_OUT,
    };
    let table = RuleTable {
        areas: vec![area],
        ..RuleTable::default()
    };
    let around = route(&table, breaking());
    let enters = |pos: BlockPos| (8..=10).contains(&pos.z) && pos.x <= 20;
    assert!(
        around.steps.iter().all(|step| !enters(step.to)),
        "{around:?}"
    );
}
