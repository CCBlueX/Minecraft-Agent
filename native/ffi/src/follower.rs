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

use crate::error::{Error, guard};
use crate::memory::{array, free, get, get_mut};
use crate::numbers::position;
use crate::player::{Input, MotionTraits, Player};
use crate::registry::value;
use crate::search::{Abilities, Step, read_abilities};
use crate::worker::{hand_over, has_worker};
use minecraft_agent::math::BlockPos;
use minecraft_agent::navigation::{self, Body, LookPurpose, Pace, Rotation, Status, Turning};
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::pathfinder::walk::{self, Jump, Move, Route};
use minecraft_agent::simulation::{self, Motion};
use std::ffi::c_void;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct View {
    pub reach: f64,
    pub sent: [f32; 2],
    pub moving: [f32; 2],
    pub most: [f32; 2],
    pub share: f32,
    pub least: f32,
    pub grain: f32,
    pub stray: f32,
    pub is_paced: u8,
    pub reserved: [u8; 7],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Hit {
    pub point: [f64; 3],
    pub pos: [i32; 3],
    pub side: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct Hands {
    pub context: *mut c_void,
    pub hold_tool: extern "C" fn(*mut c_void, *const [i32; 3]),
    pub destroy: extern "C" fn(*mut c_void, *const Hit),
    pub stop_destroying: extern "C" fn(*mut c_void),
    pub hold_block: extern "C" fn(*mut c_void) -> i32,
    pub use_item_on: extern "C" fn(*mut c_void, *const Hit) -> i32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Pressed {
    pub input: Input,
    pub look: [f32; 2],
    pub index: u32,
    pub surprises: u32,
    pub purpose: u8,
    pub is_flying: u8,
    pub reserved: [u8; 6],
}

/// @agent claude-opus-5-6
pub struct Follower {
    follower: navigation::Follower,
    traits: MotionTraits,
    motion: Motion,
}

/// @agent claude-opus-5-6
struct Limbs<'a> {
    player: simulation::Player,
    motion: &'a Motion,
    view: &'a View,
    hands: Option<&'a Hands>,
    pressed: &'a mut Pressed,
}

impl View {
    pub fn rotation(&self) -> Rotation {
        rotation(self.sent)
    }

    pub fn view(&self) -> Rotation {
        rotation(self.moving)
    }
}

impl Pressed {
    pub fn look(&mut self, rotation: Rotation, purpose: LookPurpose) {
        self.look = [rotation.y_rot, rotation.x_rot];
        self.purpose = purpose as u8 + 1;
    }
}

/// @agent claude-opus-5-6
fn rotation([y_rot, x_rot]: [f32; 2]) -> Rotation {
    Rotation { y_rot, x_rot }
}

impl Body for Limbs<'_> {
    fn player(&self) -> &simulation::Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        self.motion
    }

    fn rotation(&self) -> Rotation {
        self.view.rotation()
    }

    fn view(&self) -> Rotation {
        self.view.view()
    }

    fn turning(&self) -> Turning {
        if self.view.is_paced == 0 {
            return Turning::Instant;
        }
        Turning::Paced(Pace {
            most: rotation(self.view.most),
            share: self.view.share,
            least: self.view.least,
            grain: self.view.grain,
            stray: self.view.stray,
        })
    }

    fn reach(&self) -> f64 {
        self.view.reach
    }

    fn look(&mut self, rotation: Rotation, purpose: LookPurpose) {
        self.pressed.look(rotation, purpose);
    }

    fn press(&mut self, input: &simulation::Input) {
        self.pressed.input = input.into();
    }

    fn works_on(&self, step: &walk::Step) -> bool {
        self.hands.is_some() && (step.places.is_empty() || step.kind == Move::Pillar)
    }

    fn hold_tool(&mut self, pos: BlockPos) {
        if let Some(hands) = self.hands {
            (hands.hold_tool)(hands.context, &pos.to_array());
        }
    }

    fn destroy(&mut self, hit: &navigation::Hit) {
        if let Some(hands) = self.hands {
            (hands.destroy)(hands.context, &hit.into());
        }
    }

    fn stop_destroying(&mut self) {
        if let Some(hands) = self.hands {
            (hands.stop_destroying)(hands.context);
        }
    }

    fn hold_block(&mut self) -> bool {
        self.hands
            .is_some_and(|hands| (hands.hold_block)(hands.context) != 0)
    }

    fn use_item_on(&mut self, hit: &navigation::Hit) -> bool {
        self.hands
            .is_some_and(|hands| (hands.use_item_on)(hands.context, &hit.into()) != 0)
    }
}

impl From<&navigation::Hit> for Hit {
    fn from(hit: &navigation::Hit) -> Self {
        Self {
            point: hit.point.to_array(),
            pos: hit.pos.to_array(),
            side: hit.side as u32,
        }
    }
}

/// @agent claude-opus-5-6
fn read_step<'a>(
    step: &Step,
    cells: &mut impl Iterator<Item = &'a [i32; 3]>,
) -> Result<walk::Step, Error> {
    let mut changed = |count: u16| -> Vec<BlockPos> {
        let cells = cells.by_ref().take(usize::from(count));
        cells.map(|cell| BlockPos::from_array(*cell)).collect()
    };
    let has = |flag: u32| step.flags >> flag & 1 != 0;
    Ok(walk::Step {
        from: BlockPos::from_array(step.from),
        to: BlockPos::from_array(step.to),
        kind: value("move", step.kind, Move::from_repr(step.kind))?,
        feet: position(step.feet),
        cost: step.cost,
        breaks: changed(step.breaks),
        places: changed(step.places),
        opens: changed(step.opens),
        shift: has(0),
        edge: has(1),
        is_underwater: has(2),
        jump: has(3).then(|| Jump {
            run_up: position(step.run_up),
            takeoff: step.takeoff,
            jumps: has(4),
            air_ticks: step.air_ticks,
            margin: step.margin,
            hops: step.hops.clamp(0, 16),
            aim: position(step.aim),
        }),
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_follower_new(
    terrain: *const Arc<Terrain>,
    with: *const Abilities,
    traits: *const MotionTraits,
    break_ticks: *const f32,
    break_count: u32,
    cells: *const [i32; 3],
    start: *const [f64; 3],
    steps: *const Step,
    step_count: u32,
    changed: *const [i32; 3],
    changed_count: u32,
    out: *mut *mut Follower,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the follower")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let traits = *get(traits, "the traits")?;
        let abilities = read_abilities(&terrain, with, &traits, break_ticks, break_count, cells)?;
        let steps = array(steps, step_count, "the steps")?;
        if steps.is_empty() {
            return Err(Error::Value {
                what: "count of steps",
                value: 0,
            });
        }
        let mut changed = array(changed, changed_count, "the changed blocks")?.iter();
        let steps = steps.iter().map(|step| read_step(step, &mut changed));
        let route = Route {
            start: position(*get(start, "the start")?),
            steps: steps.collect::<Result<_, _>>()?,
            can_reach: true,
        };
        let motion = Motion::new(terrain.region().mechanics(), (&traits).into());
        *out = Box::into_raw(Box::new(Follower {
            follower: navigation::Follower::new(route, Arc::new(abilities), terrain),
            traits,
            motion,
        }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_follower_skip_to(follower: *mut Follower, index: u32) -> i32 {
    guard(|| unsafe {
        let follower = get_mut(follower, "the follower")?;
        follower.follower.skip_to(index as usize);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_follower_tick(
    follower: *mut Follower,
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    player: *const Player,
    view: *const View,
    hands: *const Hands,
    out: *mut Pressed,
) -> i32 {
    guard(|| unsafe {
        let Follower {
            follower,
            traits: last,
            motion,
        } = get_mut(follower, "the follower")?;
        let terrain = get(terrain, "the terrain")?;
        let traits = get(traits, "the traits")?;
        if traits != last {
            *last = *traits;
            *motion = Motion::new(terrain.region().mechanics(), traits.into());
        }
        let pressed = get_mut(out, "the keys")?;
        *pressed = Pressed::default();
        let player = simulation::Player::try_from(get(player, "the player")?)?;
        let hands = if hands.is_null() {
            None
        } else {
            Some(get(hands, "the hands")?)
        };
        let mut limbs = Limbs {
            player: simulation::Player {
                pos: position(player.pos.to_array()),
                ..player
            },
            motion,
            view: get(view, "the view")?,
            hands,
            pressed,
        };
        follower.is_drafted = has_worker();
        let status = follower.tick(&mut limbs, terrain, true);
        if status == Status::Moving
            && follower.is_drafted
            && let Some(draft) = follower.draft(&limbs)
        {
            hand_over(draft);
        }
        pressed.index = follower.index() as u32;
        pressed.surprises = follower.surprises();
        pressed.is_flying = follower.is_flying().into();
        Ok(match status {
            Status::Moving => 0,
            Status::Blocked => 1,
            Status::Arrived => 2,
            Status::Lost => 3,
            Status::Stuck => 4,
            Status::Cut(index) => {
                pressed.index = index as u32;
                5
            }
        })
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_follower_free(follower: *mut Follower) -> i32 {
    unsafe { free(follower) }
}
