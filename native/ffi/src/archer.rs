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
use crate::follower::View;
use crate::memory::{free, get, get_mut};
use crate::numbers::{movement, position, within};
use crate::player::{MotionTraits, Player};
use crate::puppet::{Actions, Offset, Puppet};
use crate::registry::value;
use crate::senses::Senses;
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::navigation::Rotation;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::prediction::{Place, Places};
use minecraft_agent::simulation;
use minecraft_agent::skills::shoot::{self, Clearance, Stance};
use std::mem;
use std::ptr::null;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Shot {
    pub speed: f64,
    pub gravity: f64,
    pub drag: f64,
    pub slows_first: u8,
    pub reserved: [u8; 7],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Request {
    pub shot: Shot,
    pub eye: [f64; 3],
    pub step: [f64; 3],
    pub movement: [f64; 3],
    pub target: i32,
    pub delay: u32,
    pub clearance: u8,
    pub reserved: [u8; 7],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Mixture {
    pub origin: [f64; 3],
    pub age: u32,
    pub stale_ticks: u32,
}

/// @agent claude-opus-5-6
struct HostMixture {
    mixture: Mixture,
    actions: Actions,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Aim {
    pub hit_chance: f64,
    pub flight_ticks: f64,
    pub rotation: [f32; 2],
}

/// @agent claude-opus-5-6
pub struct Archer {
    archer: shoot::Archer,
    puppet: Puppet,
    terrain: Option<Arc<Terrain>>,
}

impl From<&Shot> for simulation::Shot {
    fn from(shot: &Shot) -> Self {
        Self {
            speed: shot.speed,
            gravity: shot.gravity,
            drag: shot.drag,
            slows_first: shot.slows_first != 0,
        }
    }
}

impl shoot::Mixture for HostMixture {
    fn origin(&self) -> DVec3 {
        position(self.mixture.origin)
    }

    fn age(&self) -> u32 {
        self.mixture.age
    }

    fn stale_ticks(&self) -> u32 {
        self.mixture.stale_ticks
    }

    fn offsets_after(&self, ticks: f64) -> Places {
        let mut offsets = [Offset::default(); 32];
        let ask = self.actions.offsets_after;
        let count = ask(self.actions.context, ticks, offsets.as_mut_ptr(), 32);
        let offsets = offsets.iter().take(count as usize);
        let places = offsets.map(|offset| Place {
            weight: within(offset.weight, 0.0, 1.0e9),
            feet: position(offset.offset),
            deviation: position(offset.deviation),
            correlation: movement([offset.correlation, 0.0, 0.0]).x,
        });
        places.collect()
    }

    fn offset_after(&self, ticks: f64) -> DVec3 {
        let mut offset = [0.0; 3];
        (self.actions.offset_after)(self.actions.context, ticks, &raw mut offset);
        position(offset)
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_new(
    senses: *const Senses,
    actions: *const Actions,
    aim_height: f64,
    out: *mut *mut Archer,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the archer")?;
        let catalog = Arc::clone(&get(senses, "the senses")?.catalog);
        let mut archer = shoot::Archer::default();
        let actions = *get(actions, "the actions")?;
        archer.aim_height = (!aim_height.is_nan()).then_some(aim_height);
        archer.are_allies = Box::new(move |one, other| actions.are_allies(one, other));
        archer.required_hit_chance =
            Box::new(move |distance, overdrawn| actions.required_hit_chance(distance, overdrawn));
        *out = Box::into_raw(Box::new(Archer {
            archer,
            puppet: Puppet::new(actions, catalog),
            terrain: None,
        }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_tick(
    archer: *mut Archer,
    senses: *mut Senses,
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    player: *const Player,
    view: *const View,
    lag: f64,
) -> i32 {
    guard(|| unsafe {
        let Archer {
            archer,
            puppet,
            terrain: known,
        } = get_mut(archer, "the archer")?;
        let senses = get_mut(senses, "the senses")?;
        let terrain = known.insert(Arc::clone(get(terrain, "the terrain")?));
        puppet.place(terrain.region().mechanics(), traits, player, view)?;
        archer.lag = lag.max(0.0).clamp(0.0, 40.0);
        mem::swap(&mut puppet.senses, senses);
        archer.tick(puppet, terrain.region());
        mem::swap(&mut puppet.senses, senses);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_block_placed(archer: *mut Archer, pos: *const [i32; 3]) -> i32 {
    guard(|| unsafe {
        let pos = BlockPos::from_array(*get(pos, "the block")?);
        get_mut(archer, "the archer")?.archer.block_placed(pos);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_clear(archer: *mut Archer) -> i32 {
    guard(|| unsafe {
        get_mut(archer, "the archer")?.archer.clear();
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_expect(
    archer: *mut Archer,
    senses: *mut Senses,
    target: i32,
    ticks: f64,
    out: *mut [f64; 3],
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the position")?;
        let senses = get_mut(senses, "the senses")?;
        let ticks = ticks.max(0.0).clamp(0.0, 200.0);
        let pos = get_mut(archer, "the archer")?.see(senses, |archer, puppet, terrain| {
            archer.expect(puppet, terrain.region(), target, ticks)
        });
        if let Some(pos) = pos {
            *out = pos.to_array();
        }
        Ok(pos.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_aim(
    archer: *mut Archer,
    senses: *mut Senses,
    request: *const Request,
    mixture: *const Mixture,
    out: *mut Aim,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the aim")?;
        let archer = get_mut(archer, "the archer")?;
        let aim = archer.ask(
            senses,
            request,
            mixture,
            |archer, puppet, terrain, request| archer.aim(puppet, terrain.region(), request),
        )?;
        if let Some(aim) = aim {
            *out = Aim {
                hit_chance: aim.hit_chance,
                flight_ticks: aim.flight_ticks,
                rotation: [aim.rotation.y_rot, aim.rotation.x_rot],
            };
        }
        Ok(aim.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_should_shoot(
    archer: *mut Archer,
    senses: *mut Senses,
    request: *const Request,
    mixture: *const Mixture,
    y_rot: f32,
    x_rot: f32,
    overdrawn: u32,
) -> i32 {
    guard(|| unsafe {
        let archer = get_mut(archer, "the archer")?;
        let view = Rotation { y_rot, x_rot };
        let is_due = archer.ask(
            senses,
            request,
            mixture,
            |archer, puppet, terrain, request| {
                let is_due = archer.is_due(puppet, terrain.region(), request, overdrawn, view);
                is_due.then_some(())
            },
        )?;
        Ok(is_due.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_is_steady(
    archer: *mut Archer,
    senses: *mut Senses,
    request: *const Request,
    y_rot: f32,
    x_rot: f32,
    overdrawn: u32,
) -> i32 {
    guard(|| unsafe {
        let archer = get_mut(archer, "the archer")?;
        let view = Rotation { y_rot, x_rot };
        let is_steady = archer.ask(
            senses,
            request,
            null(),
            |archer, puppet, terrain, request| {
                let is_steady =
                    archer.is_steady(puppet, terrain.region(), request, overdrawn, view);
                is_steady.then_some(())
            },
        )?;
        Ok(is_steady.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_free(archer: *mut Archer) -> i32 {
    unsafe { free(archer) }
}

impl Archer {
    unsafe fn ask<T>(
        &mut self,
        senses: *mut Senses,
        request: *const Request,
        mixture: *const Mixture,
        ask: impl FnOnce(&mut shoot::Archer, &Puppet, &Terrain, &shoot::Request) -> Option<T>,
    ) -> Result<Option<T>, Error> {
        let (senses, request) =
            unsafe { (get_mut(senses, "the senses")?, get(request, "the request")?) };
        let clearance = request.clearance;
        let mixture = unsafe { mixture.as_ref() }.map(|mixture| HostMixture {
            mixture: *mixture,
            actions: self.puppet.actions,
        });
        let request = shoot::Request {
            target: request.target,
            shot: (&request.shot).into(),
            clearance: value("clearance", clearance, Clearance::from_repr(clearance))?,
            delay: request.delay.min(200),
            mixture: mixture
                .as_ref()
                .map(|mixture| mixture as &dyn shoot::Mixture),
            stance: Some(Stance {
                eye: position(request.eye),
                step: movement(request.step),
                movement: movement(request.movement),
            }),
        };
        Ok(self.see(senses, |archer, puppet, terrain| {
            ask(archer, puppet, terrain, &request)
        }))
    }

    fn see<T>(
        &mut self,
        senses: &mut Senses,
        ask: impl FnOnce(&mut shoot::Archer, &Puppet, &Terrain) -> Option<T>,
    ) -> Option<T> {
        let terrain = self.terrain.as_ref()?;
        mem::swap(&mut self.puppet.senses, senses);
        let answer = ask(&mut self.archer, &self.puppet, terrain);
        mem::swap(&mut self.puppet.senses, senses);
        answer
    }
}
