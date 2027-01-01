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
use crate::error::guard;
use crate::follower::View;
use crate::memory::{free, get, get_mut};
use crate::player::{MotionTraits, Player};
use crate::puppet::{Actions, Puppet};
use crate::registry::value;
use crate::senses::Senses;
use minecraft_agent::math::BlockPos;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation;
use minecraft_agent::skills::shoot::{self, Clearance};
use std::mem;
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
        archer.aim_height = (!aim_height.is_nan()).then_some(aim_height);
        *out = Box::into_raw(Box::new(Archer {
            archer,
            puppet: Puppet::new(*get(actions, "the actions")?, catalog),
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
    target: i32,
    shot: *const Shot,
    clearance: u8,
    out: *mut Aim,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the aim")?;
        let senses = get_mut(senses, "the senses")?;
        let shot = get(shot, "the shot")?.into();
        let clearance = value("clearance", clearance, Clearance::from_repr(clearance))?;
        let aim = get_mut(archer, "the archer")?.see(senses, |archer, puppet, terrain| {
            archer.aim_at(puppet, terrain.region(), target, shot, clearance)
        });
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
    target: i32,
    shot: *const Shot,
    overdrawn: u32,
) -> i32 {
    guard(|| unsafe {
        let senses = get_mut(senses, "the senses")?;
        let shot = get(shot, "the shot")?.into();
        let is_due = get_mut(archer, "the archer")?.see(senses, |archer, puppet, terrain| {
            archer
                .should_shoot(puppet, terrain.region(), target, shot, overdrawn)
                .then_some(())
        });
        Ok(is_due.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_archer_free(archer: *mut Archer) -> i32 {
    unsafe { free(archer) }
}

impl Archer {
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
