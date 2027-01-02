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

use crate::math::{BlockPos, IVec3};
use crate::world::{BlockFlag, BlockKind, BlockKinds, Fluid, Registry, VoxelShape, bits};

pub(crate) const LOUD: u8 =
    bits::INSIDE | bits::FLUID | bits::CLIMBABLE | bits::SURFACE | bits::UNKNOWN;
const HAZARDS: BlockKinds = BlockKinds::of(&[
    BlockKind::Fire,
    BlockKind::Cobweb,
    BlockKind::SweetBerryBush,
    BlockKind::PowderSnow,
    BlockKind::WitherRose,
    BlockKind::Magma,
    BlockKind::Campfire,
    BlockKind::Cactus,
]);

pub(super) mod class {
    pub const SOLID: u16 = 1;
    pub const SHAPED: u16 = 2;
    pub const HAZARD: u16 = 4;
    pub const WATER: u16 = 8;
    pub const CLIMB: u16 = 16;
    pub const ODD: u16 = 32;
    pub const CLOSED: u16 = 64;
    pub const TRAPDOOR: u16 = 128;
    pub const COSTLY: u16 = 256;
    pub const KEPT: u16 = 512;
    pub const FILLED: u16 = 1024;
    pub const CARRIES: u16 = 2048;
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BlockRule {
    pub can_enter: bool,
    pub can_break: bool,
    pub can_replace: bool,
    pub cost: f32,
}

impl Default for BlockRule {
    fn default() -> Self {
        Self {
            can_enter: true,
            can_break: true,
            can_replace: true,
            cost: 0.0,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Area {
    pub min: BlockPos,
    pub max: BlockPos,
    pub rule: BlockRule,
}

impl Area {
    pub fn contains(&self, pos: BlockPos) -> bool {
        pos.cmpge(self.min).all() && pos.cmple(self.max).all()
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Link {
    pub from: BlockPos,
    pub to: BlockPos,
    pub cost: f64,
}

/// @agent claude-opus-5-6
pub trait Host {
    fn rule(&self, state: u16, registry: &Registry) -> BlockRule {
        let _ = (state, registry);
        BlockRule::default()
    }

    fn areas(&self) -> Vec<Area> {
        Vec::new()
    }

    fn links(&self) -> Vec<Link> {
        Vec::new()
    }
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Rules {
    classes: Box<[u16]>,
    blocks: Box<[BlockRule]>,
    areas: Box<[Area]>,
    links: Box<[Link]>,
    has_costs: bool,
    has_quiet_hazards: bool,
}

/// @agent claude-opus-5-6
struct Vanilla;

impl Host for Vanilla {}

impl Host for Rules {
    fn rule(&self, state: u16, _: &Registry) -> BlockRule {
        self.blocks[usize::from(state)]
    }

    fn areas(&self) -> Vec<Area> {
        self.areas.to_vec()
    }

    fn links(&self) -> Vec<Link> {
        self.links.to_vec()
    }
}

impl Rules {
    pub fn vanilla(registry: &Registry) -> Self {
        Self::new(registry, &Vanilla)
    }

    pub fn new(registry: &Registry, host: &impl Host) -> Self {
        let count = registry.states().len();
        let rules: Vec<BlockRule> = (0..count)
            .map(|state| host.rule(state as u16, registry))
            .collect();
        let mut links = host.links();
        links.retain(|link| link.cost.is_finite());
        links.sort_by_key(|link| link.from.to_array());
        let areas = host.areas();
        let classes: Box<[u16]> = rules
            .iter()
            .enumerate()
            .map(|(state, rule)| class_of(registry, state as u16, rule))
            .collect();
        let is_quiet = |state: usize| registry.bits(state as u16) & LOUD == 0;
        Self {
            has_quiet_hazards: areas.iter().any(|area| !area.rule.can_enter)
                || (0..classes.len())
                    .any(|state| classes[state] & class::HAZARD != 0 && is_quiet(state)),
            has_costs: rules.iter().any(|rule| rule.cost != 0.0)
                || areas.iter().any(|area| area.rule.cost != 0.0),
            classes,
            blocks: rules.into(),
            areas: areas.into(),
            links: links.into(),
        }
    }

    pub fn areas(&self) -> &[Area] {
        &self.areas
    }

    pub fn links(&self) -> &[Link] {
        &self.links
    }

    pub(crate) fn links_from(&self, pos: BlockPos) -> &[Link] {
        let key = pos.to_array();
        let start = self
            .links
            .partition_point(|link| link.from.to_array() < key);
        let count = self.links[start..].partition_point(|link| link.from == pos);
        &self.links[start..start + count]
    }

    #[inline(always)]
    pub(super) fn class(&self, state: u16) -> u16 {
        self.classes[usize::from(state)]
    }

    pub(super) fn cost(&self, state: u16) -> f64 {
        f64::from(self.blocks[usize::from(state)].cost)
    }

    #[inline(always)]
    pub(crate) fn has_costs(&self) -> bool {
        self.has_costs
    }

    #[inline(always)]
    pub(crate) fn has_quiet_hazards(&self) -> bool {
        self.has_quiet_hazards
    }

    pub(crate) fn has_discounts(&self) -> bool {
        self.blocks.iter().any(|rule| rule.cost < 0.0)
            || self.areas.iter().any(|area| area.rule.cost < 0.0)
            || self.links.iter().any(|link| link.cost < 0.0)
    }
}

/// @agent claude-opus-5-6
pub(super) fn shape_class(shape: &VoxelShape) -> u16 {
    if shape.is_empty() {
        0
    } else if shape.is_block() {
        class::SOLID
    } else {
        class::SHAPED
    }
}

/// @agent claude-opus-5-6
fn class_of(registry: &Registry, id: u16, rule: &BlockRule) -> u16 {
    let state = registry.state(id);
    let block = registry.block(id);
    let when = |is_set: bool, class: u16| if is_set { class } else { 0 };
    let is_hazard = state.fluid.fluid == Fluid::Lava && !state.fluid.is_empty()
        || block.kinds.contains_any(HAZARDS)
        || !rule.can_enter;
    let is_trapdoor = block.is(BlockKind::Trapdoor);
    let can_open = !state.is(BlockFlag::Open)
        && state.toggled != id
        && (block.is(BlockKind::FenceGate)
            || (is_trapdoor || block.is(BlockKind::Door)) && block.is(BlockKind::OpensByHand));
    let is_odd = block.speed_factor < 1.0
        || block.jump_factor < 1.0
        || block.friction != 0.6
        || block.is(BlockKind::Slime);
    let is_scaffolding = block.is(BlockKind::Scaffolding);
    let shape = if is_scaffolding {
        class::CARRIES
    } else {
        shape_class(registry.collision_shape(id))
    };
    shape
        | when(is_hazard, class::HAZARD)
        | when(
            state.fluid.fluid == Fluid::Water && !state.fluid.is_empty(),
            class::WATER,
        )
        | when(block.is(BlockKind::Climbable), class::CLIMB)
        | when(is_odd, class::ODD)
        | when(can_open, class::CLOSED)
        | when(is_trapdoor, class::TRAPDOOR)
        | when(rule.cost != 0.0, class::COSTLY)
        | when(!rule.can_break || state.is(BlockFlag::Air), class::KEPT)
        | when(
            !rule.can_replace || !state.is(BlockFlag::Replaceable),
            class::FILLED,
        )
}

/// @agent claude-opus-5-6
pub(super) fn cells_of(area: &Area, min: BlockPos, size: BlockPos) -> Option<(IVec3, IVec3)> {
    let low = (area.min - min).max(IVec3::ZERO);
    let high = (area.max - min).min(size - 1);
    low.cmple(high).all().then_some((low, high))
}
