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
use crate::memory::{array, array_mut, get, get_mut};
use crate::numbers::within;
use crate::registry::value;
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::simulation::{self, ItemUse, LedgeStop, Motion, Pose, Stuck};
use minecraft_agent::world::Region;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Player {
    pub pos: [f64; 3],
    pub delta_movement: [f64; 3],
    pub fall_distance: f64,
    pub support: [i32; 3],
    pub moved_distance: f32,
    pub steps: i32,
    pub has_support: u8,
    pub jump_delay: u8,
    pub sprint_window: u8,
    pub pose: u8,
    pub stuck: u8,
    pub on_ground: u8,
    pub on_ground_without_blocks: u8,
    pub horizontal_collision: u8,
    pub minor_horizontal_collision: u8,
    pub is_sprinting: u8,
    pub is_swimming: u8,
    pub was_sneaking: u8,
    pub had_forward: u8,
    pub is_eye_in_water: u8,
    pub is_in_powder_snow: u8,
    pub reserved: [u8; 5],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Input {
    pub y_rot: f32,
    pub x_rot: f32,
    pub forward: i8,
    pub left: i8,
    pub jump: u8,
    pub sneak: u8,
    pub sprint: u8,
    pub ledge_stop: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, PartialEq)]
#[repr(C)]
pub struct MotionTraits {
    pub gravity: f64,
    pub bounciness: f64,
    pub safe_fall_distance: f64,
    pub fall_damage_multiplier: f64,
    pub walking_speed: f32,
    pub sprinting_speed: f32,
    pub sneaking_speed: f32,
    pub jump_strength: f32,
    pub jump_boost: f32,
    pub step_height: f32,
    pub friction_modifier: f32,
    pub air_drag_modifier: f32,
    pub water_efficiency: f32,
    pub movement_efficiency: f32,
    pub scale: f32,
    pub item_speed: f32,
    pub submerged_mining_speed: f32,
    pub air_per_tick: f32,
    pub levitation: i32,
    pub has_levitation: u8,
    pub has_slow_falling: u8,
    pub has_dolphins_grace: u8,
    pub has_weaving: u8,
    pub walks_on_powder_snow: u8,
    pub can_sprint: u8,
    pub sprint_window: u8,
    pub is_using_item: u8,
    pub item_can_sprint: u8,
    pub reserved: [u8; 3],
}

impl From<&simulation::Player> for Player {
    fn from(player: &simulation::Player) -> Self {
        Self {
            pos: player.pos.to_array(),
            delta_movement: player.delta_movement.to_array(),
            fall_distance: player.fall_distance,
            support: player.support.unwrap_or_default().to_array(),
            moved_distance: player.moved_distance,
            steps: player.steps,
            has_support: player.support.is_some().into(),
            jump_delay: player.jump_delay,
            sprint_window: player.sprint_window,
            pose: player.pose as u8,
            stuck: player.stuck as u8,
            on_ground: player.on_ground.into(),
            on_ground_without_blocks: player.on_ground_without_blocks.into(),
            horizontal_collision: player.horizontal_collision.into(),
            minor_horizontal_collision: player.minor_horizontal_collision.into(),
            is_sprinting: player.is_sprinting.into(),
            is_swimming: player.is_swimming.into(),
            was_sneaking: player.was_sneaking.into(),
            had_forward: player.had_forward.into(),
            is_eye_in_water: player.is_eye_in_water.into(),
            is_in_powder_snow: player.is_in_powder_snow.into(),
            reserved: [0; 5],
        }
    }
}

impl TryFrom<&Player> for simulation::Player {
    type Error = Error;

    fn try_from(player: &Player) -> Result<Self, Error> {
        let support = BlockPos::from_array(player.support);
        Ok(Self {
            pos: DVec3::from_array(player.pos),
            delta_movement: DVec3::from_array(player.delta_movement),
            fall_distance: player.fall_distance,
            support: (player.has_support != 0).then_some(support),
            jump_delay: player.jump_delay,
            sprint_window: player.sprint_window,
            pose: value("pose", player.pose, Pose::from_repr(player.pose))?,
            stuck: value("stuck state", player.stuck, Stuck::from_repr(player.stuck))?,
            on_ground: player.on_ground != 0,
            on_ground_without_blocks: player.on_ground_without_blocks != 0,
            horizontal_collision: player.horizontal_collision != 0,
            minor_horizontal_collision: player.minor_horizontal_collision != 0,
            is_sprinting: player.is_sprinting != 0,
            is_swimming: player.is_swimming != 0,
            was_sneaking: player.was_sneaking != 0,
            had_forward: player.had_forward != 0,
            is_eye_in_water: player.is_eye_in_water != 0,
            is_in_powder_snow: player.is_in_powder_snow != 0,
            moved_distance: player.moved_distance,
            steps: player.steps,
            ..Self::default()
        })
    }
}

impl From<&simulation::Input> for Input {
    fn from(input: &simulation::Input) -> Self {
        Self {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
            forward: input.forward,
            left: input.left,
            jump: input.jump.into(),
            sneak: input.sneak.into(),
            sprint: input.sprint.into(),
            ledge_stop: input.ledge_stop as u8,
            reserved: [0; 2],
        }
    }
}

impl TryFrom<&Input> for simulation::Input {
    type Error = Error;

    fn try_from(input: &Input) -> Result<Self, Error> {
        let ledge_stop = LedgeStop::from_repr(input.ledge_stop);
        Ok(Self {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
            forward: input.forward,
            left: input.left,
            jump: input.jump != 0,
            sneak: input.sneak != 0,
            sprint: input.sprint != 0,
            ledge_stop: value("ledge stop", input.ledge_stop, ledge_stop)?,
            ..Self::default()
        })
    }
}

impl From<&MotionTraits> for simulation::MotionTraits {
    fn from(traits: &MotionTraits) -> Self {
        Self {
            walking_speed: traits.walking_speed,
            sprinting_speed: traits.sprinting_speed,
            sneaking_speed: traits.sneaking_speed,
            jump_strength: traits.jump_strength,
            jump_boost: traits.jump_boost,
            step_height: traits.step_height,
            gravity: within(traits.gravity, -1.0, 1.0),
            safe_fall_distance: traits.safe_fall_distance,
            fall_damage_multiplier: traits.fall_damage_multiplier,
            friction_modifier: traits.friction_modifier,
            air_drag_modifier: traits.air_drag_modifier,
            water_efficiency: traits.water_efficiency,
            movement_efficiency: traits.movement_efficiency,
            bounciness: traits.bounciness,
            scale: traits.scale,
            submerged_mining_speed: traits.submerged_mining_speed,
            air_per_tick: traits.air_per_tick,
            levitation: (traits.has_levitation != 0).then_some(traits.levitation),
            has_slow_falling: traits.has_slow_falling != 0,
            has_dolphins_grace: traits.has_dolphins_grace != 0,
            has_weaving: traits.has_weaving != 0,
            walks_on_powder_snow: traits.walks_on_powder_snow != 0,
            can_sprint: traits.can_sprint != 0,
            sprint_window: traits.sprint_window,
            item_use: (traits.is_using_item != 0).then_some(ItemUse {
                speed: traits.item_speed,
                can_sprint: traits.item_can_sprint != 0,
            }),
            ..Self::default()
        }
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_player_tick(
    region: *const Region,
    traits: *const MotionTraits,
    player: *mut Player,
    inputs: *const Input,
    input_count: u32,
    path: *mut Player,
) -> i32 {
    guard(|| unsafe {
        let region = get(region, "the region")?;
        let player = get_mut(player, "the player")?;
        let inputs = array(inputs, input_count, "the inputs")?;
        let path_count = if path.is_null() { 0 } else { input_count };
        let path = array_mut(path, path_count, "the path")?;
        let motion = Motion::new(region.mechanics(), get(traits, "the traits")?.into());
        let mut next = simulation::Player::try_from(&*player)?;
        for (index, input) in inputs.iter().enumerate() {
            next.tick(region, &motion, &input.try_into()?);
            if let Some(at) = path.get_mut(index) {
                *at = (&next).into();
            }
        }
        *player = (&next).into();
        Ok(0)
    })
}
