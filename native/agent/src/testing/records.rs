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

use crate::math::{Aabb, BlockPos, DVec3, Direction, IVec3};
use crate::pathfinder::route::{Blocks, Goal, Limits, Near, Stage};
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::{Abilities, Jump, Move, Search};
use crate::simulation::MotionTraits;
use crate::world::{
    Block, BlockFlags, BlockKinds, BlockState, CELLS, Fluid, FluidState, Mechanics, Palette,
    Registry, VoxelShape, World, WorldBorder, section_pos,
};
use rustc_hash::FxHashSet;
use std::str::FromStr;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct RecordedStep {
    pub kind: Move,
    pub to: BlockPos,
    pub cost: f64,
    pub jump: Option<Jump>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Record {
    pub name: String,
    pub terrain: Arc<Terrain>,
    pub start: DVec3,
    pub goal: String,
    pub abilities: Arc<Abilities>,
    pub max_nodes: u32,
    pub result: String,
    pub cost: f64,
    pub polls: u32,
    pub end: BlockPos,
    pub micros: f64,
    pub allocated_bytes: f64,
    pub live_bytes: f64,
    pub steps: Vec<RecordedStep>,
}

impl Record {
    pub fn goal(&self) -> Arc<dyn Goal> {
        let mut words = self.goal.split(' ');
        let kind = words.next().unwrap_or_default();
        let near = |words: &mut Words| Near {
            center: vec(words),
            radius: next(words),
        };
        match kind {
            "block" => Arc::new(Blocks(positions(&mut words))),
            "near" => Arc::new(near(&mut words)),
            _ => {
                let goal = Arc::new(near(&mut words));
                let range = next(&mut words);
                Arc::new(Stage::new(
                    goal,
                    self.start,
                    range,
                    Arc::clone(&self.terrain),
                ))
            }
        }
    }

    pub fn search(&self) -> Search {
        self.search_in(Arc::clone(&self.terrain))
    }

    pub fn search_in(&self, terrain: Arc<Terrain>) -> Search {
        let limits = Limits {
            max_nodes: self.max_nodes,
            ..Limits::default()
        };
        Search::new(
            terrain,
            Arc::clone(&self.abilities),
            self.start,
            self.goal(),
            limits,
        )
    }

    pub fn fresh_terrain(&self) -> Arc<Terrain> {
        let region = self.terrain.region().clone();
        let rules = Arc::new(Rules::vanilla(region.registry()));
        Arc::new(Terrain::new(region, rules, self.abilities.passage()))
    }
}

type Words<'a> = std::str::Split<'a, char>;

/// @agent claude-opus-5-6
fn next<T: FromStr>(words: &mut Words) -> T {
    let word = words.next().expect("the line goes on");
    let Ok(value) = word.parse() else {
        panic!("{word} is no value");
    };
    value
}

/// @agent claude-opus-5-6
fn is_set(words: &mut Words) -> bool {
    next::<u8>(words) == 1
}

/// @agent claude-opus-5-6
fn pos(words: &mut Words) -> BlockPos {
    IVec3::new(next(words), next(words), next(words))
}

/// @agent claude-opus-5-6
fn vec(words: &mut Words) -> DVec3 {
    DVec3::new(next(words), next(words), next(words))
}

/// @agent claude-opus-5-6
fn positions(words: &mut Words) -> Vec<BlockPos> {
    (0..next(words)).map(|_| pos(words)).collect()
}

/// @agent claude-opus-5-6
fn shape(words: &mut Words) -> VoxelShape {
    let boxes: Vec<Aabb> = (0..next(words))
        .map(|_| Aabb::new(vec(words), vec(words)))
        .collect();
    match &boxes[..] {
        [only] => VoxelShape::create(*only),
        boxes => VoxelShape::from_boxes(boxes),
    }
}

/// @agent claude-opus-5-6
fn block(words: &mut Words) -> Block {
    Block {
        friction: next(words),
        speed_factor: next(words),
        jump_factor: next(words),
        bounce_restitution: next(words),
        fall_distance_reduction: next(words),
        kinds: BlockKinds(next(words)),
    }
}

/// @agent claude-opus-5-6
fn state(words: &mut Words) -> BlockState {
    let (block, collision_shape) = (next(words), next(words));
    BlockState {
        block,
        collision_shape,
        outline_shape: collision_shape,
        toggled: next(words),
        flags: BlockFlags(next(words)),
        fluid: FluidState {
            fluid: match next::<u8>(words) {
                0 => Fluid::Empty,
                1 => Fluid::Water,
                _ => Fluid::Lava,
            },
            amount: next(words),
            is_source: is_set(words),
        },
        sturdy_faces: 0,
        facing: u8::try_from(next::<i8>(words))
            .ok()
            .and_then(Direction::from_repr),
        destroy_speed: next(words),
    }
}

/// @agent claude-opus-5-6
fn step(words: &mut Words) -> RecordedStep {
    let kind = match words.next() {
        Some("TRAVERSE") => Move::Traverse,
        Some("DIAGONAL") => Move::Diagonal,
        Some("ASCEND") => Move::Ascend,
        Some("FALL") => Move::Fall,
        Some("PARKOUR") => Move::Parkour,
        Some("PILLAR") => Move::Pillar,
        Some("DOWNWARD") => Move::Downward,
        Some("SWIM") => Move::Swim,
        Some("CLIMB_UP") => Move::ClimbUp,
        Some("CLIMB_DOWN") => Move::ClimbDown,
        other => panic!("{other:?} is no move"),
    };
    let (to, cost) = (pos(words), next(words));
    let is_jump = words.any(|word| word == "jump");
    RecordedStep {
        kind,
        to,
        cost,
        jump: is_jump.then(|| Jump {
            run_up: vec(words),
            takeoff: next(words),
            jumps: is_set(words),
            air_ticks: next(words),
            margin: next(words),
            hops: next(words),
            aim: vec(words),
        }),
    }
}

/// @agent claude-opus-5-6
fn terrain(
    registry: &Arc<Registry>,
    min: BlockPos,
    size: BlockPos,
    border: WorldBorder,
    cells: &[u16],
    abilities: &Abilities,
) -> Arc<Terrain> {
    let mut world = World::new(Arc::clone(registry), -64, 384);
    world.border = border;
    let low = min - IVec3::new(16, 32, 16);
    let high = min + size + IVec3::new(16, 32, 16);
    let (low, high) = (section_pos(low), section_pos(high));
    for x in low.x..=high.x {
        for z in low.z..=high.z {
            for y in low.y.max(-4)..=high.y.min(19) {
                let corner: BlockPos = IVec3::new(x, y, z) << 4;
                let mut states = Box::new([0; CELLS]);
                for (index, state) in states.iter_mut().enumerate() {
                    let index = index as i32;
                    let inside: BlockPos = IVec3::new(index & 15, index >> 8, index >> 4 & 15);
                    let at: BlockPos = corner + inside - min;
                    if at.cmpge(IVec3::ZERO).all() && at.cmplt(size).all() {
                        *state = cells[((at.x * size.z + at.z) * size.y + at.y) as usize];
                    }
                }
                let palette = if states.iter().all(|state| *state == 0) {
                    Palette::Uniform(0)
                } else {
                    Palette::Cells(states)
                };
                world
                    .put_section(IVec3::new(x, y, z), &palette, Vec::new())
                    .expect("the recorded world is inside its height");
            }
        }
    }
    let region = world.region(low << 4, (high << 4) + 15);
    let rules = Arc::new(Rules::vanilla(registry));
    Arc::new(Terrain::new(region, rules, abilities.passage()))
}

/// @agent claude-opus-5-6
pub fn read_records(text: &str) -> Vec<Record> {
    let (mut shapes, mut blocks, mut states) = (Vec::new(), Vec::new(), Vec::new());
    let mut lines = text.lines().peekable();
    while let Some(line) = lines.next_if(|line| !line.starts_with("case ")) {
        let mut words = line.split(' ');
        match words.next() {
            Some("shape") => shapes.push(shape(&mut words)),
            Some("block") => blocks.push(block(&mut words)),
            Some("state") => states.push(state(&mut words)),
            _ => {}
        }
    }
    let count = states.len();
    let registry = Registry::new(Mechanics::V26_4_1, blocks, states, shapes);
    let registry = Arc::new(registry.expect("the recorded blocks are complete"));
    let mut records = Vec::new();
    while lines.peek().is_some() {
        records.push(record(&registry, count, &mut lines));
    }
    records
}

/// @agent claude-opus-5-6
fn record<'a>(
    registry: &Arc<Registry>,
    states: usize,
    lines: &mut impl Iterator<Item = &'a str>,
) -> Record {
    let mut line = |key: &str| {
        let line = lines.next().expect("the record goes on");
        let Some(rest) = line.strip_prefix(key) else {
            panic!("{line} is not {key}");
        };
        rest.trim_start().split(' ')
    };
    let name = line("case").collect();
    let words = &mut line("box");
    let (min, size) = (pos(words), pos(words));
    let words = &mut line("border");
    let border = WorldBorder {
        min_x: next(words),
        min_z: next(words),
        max_x: next(words),
        max_z: next(words),
    };
    let mut cells: Vec<u16> = Vec::new();
    for run in line("cells") {
        let (count, state) = run.split_once('*').expect("a run of one state");
        let count: usize = count.parse().expect("a count");
        cells.extend(std::iter::repeat_n(
            state.parse::<u16>().expect("a state"),
            count,
        ));
    }
    let start = vec(&mut line("start"));
    let goal = line("goal").collect::<Vec<_>>().join(" ");
    let words = &mut line("walk");
    let (can_break, can_place) = (is_set(words), is_set(words));
    let placeable_blocks: u32 = next(words);
    let mut abilities = Abilities {
        placeable_blocks: if can_place { placeable_blocks } else { 0 },
        can_parkour: is_set(words),
        risky_jumps: is_set(words),
        can_sprint: is_set(words),
        safe_fall: next(words),
        water_fall: next(words),
        air: next(words),
        max_dive: 300,
        jump_climbs: is_set(words),
        bridge_ticks: next(words),
        health: next(words),
        safe_bridges: is_set(words),
        can_open_doors: is_set(words),
        ..Abilities::default()
    };
    let words = &mut line("traits");
    let speed: f32 = next(words);
    abilities.traits = MotionTraits {
        jump_strength: next(words),
        jump_boost: next(words),
        can_sprint: true,
        ..MotionTraits::default().with_speed(f64::from(speed))
    };
    let ticks: f32 = next(&mut line("breakTicks"));
    abilities.break_ticks = can_break.then(|| vec![ticks; states].into());
    let mut set =
        |key: &str| -> FxHashSet<BlockPos> { positions(&mut line(key)).into_iter().collect() };
    abilities.avoid = set("avoid");
    abilities.unbreakable = set("unbreakable");
    abilities.reserved = set("reserved");
    let max_nodes = next(&mut line("limit"));
    let mut words = line("result");
    let result = words.next().unwrap_or_default().to_owned();
    let words = &mut words;
    let terrain = terrain(registry, min, size, border, &cells, &abilities);
    let mut record = Record {
        name,
        terrain,
        start,
        goal,
        abilities: Arc::new(abilities),
        max_nodes,
        result,
        cost: next(words),
        polls: next(words),
        end: pos(words),
        micros: next(words),
        allocated_bytes: next(words),
        live_bytes: 0.0,
        steps: Vec::new(),
    };
    for line in lines {
        let mut words = line.split(' ');
        match words.next() {
            Some("live") => record.live_bytes = next(&mut words),
            Some("step") => record.steps.push(step(&mut words)),
            _ => break,
        }
    }
    record
}
