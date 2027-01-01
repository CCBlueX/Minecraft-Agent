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
use crate::follower::{Pressed, View};
use crate::memory::{free, get, get_mut};
use crate::numbers::position;
use crate::player::{Input, MotionTraits, Player};
use crate::puppet::{Actions, Puppet};
use crate::senses::Senses;
use minecraft_agent::navigation::Body;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation;
use minecraft_agent::skills::{Task, void_rescue};
use std::mem;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub struct VoidRescue {
    rescue: void_rescue::VoidRescue,
    puppet: Puppet,
    tick: u64,
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_void_rescue_new(
    senses: *const Senses,
    actions: *const Actions,
    out: *mut *mut VoidRescue,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the rescue")?;
        let catalog = Arc::clone(&get(senses, "the senses")?.catalog);
        *out = Box::into_raw(Box::new(VoidRescue {
            rescue: void_rescue::VoidRescue::default(),
            puppet: Puppet::new(*get(actions, "the actions")?, catalog),
            tick: 0,
        }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_void_rescue_tick(
    rescue: *mut VoidRescue,
    senses: *mut Senses,
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    player: *const Player,
    view: *const View,
    is_using_item: u8,
    spawn: *const [f64; 3],
    pressed: *mut Pressed,
) -> i32 {
    guard(|| unsafe {
        let VoidRescue {
            rescue,
            puppet,
            tick,
        } = get_mut(rescue, "the rescue")?;
        let senses = get_mut(senses, "the senses")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let (region, pressed) = (terrain.region(), get_mut(pressed, "the keys")?);
        puppet.place(region.mechanics(), traits, player, view)?;
        puppet.is_using_item = is_using_item != 0;
        rescue.spawn = spawn.as_ref().map(|spawn| position(*spawn));
        *tick += 1;
        mem::swap(&mut puppet.senses, senses);
        let keys = rescue.step(puppet, region, *tick);
        mem::swap(&mut puppet.senses, senses);
        if let Some(keys) = keys {
            puppet.press(&keys);
        }
        *pressed = puppet.pressed;
        Ok(keys.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_void_rescue_guard(
    rescue: *mut VoidRescue,
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    player: *const Player,
    view: *const View,
    input: *mut Input,
) -> i32 {
    guard(|| unsafe {
        let VoidRescue { rescue, puppet, .. } = get_mut(rescue, "the rescue")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let input = get_mut(input, "the keys")?;
        puppet.place(terrain.region().mechanics(), traits, player, view)?;
        let keys = simulation::Input::try_from(&*input)?;
        let held = rescue.guard(puppet, &terrain, keys);
        *input = (&held).into();
        Ok((held != keys).into())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_void_rescue_free(rescue: *mut VoidRescue) -> i32 {
    unsafe { free(rescue) }
}
