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

mod bot;
mod catalog;
mod components;
mod digging;
mod enchantments;
mod entities;
pub(crate) mod hands;
mod hud;
mod interpolation;
mod limbs;
mod packets;
mod recipes;
pub(crate) mod stacks;
pub(crate) mod tools;

pub(crate) use bot::Bot;
pub(crate) use catalog::{catalog, spending_catalog};
pub(crate) use components::can_glide_using;
#[cfg(test)]
pub(crate) use digging::{DestroySpeed, Digging, Stroke};

pub(crate) use digging::{DugBlocks, release_dug};
pub(crate) use enchantments::Enchantments;
pub(crate) use entities::look_around;
pub(crate) use hands::{Hands, tick_hands, update_hands};
pub(crate) use hud::update_hud;
pub(crate) use interpolation::{Interpolations, tick_interpolations, update_interpolations};
pub(crate) use limbs::Limbs;
pub(crate) use packets::{Cooldowns, Fallen, Offers, reset_slots, tick_senses, update_senses};
pub(crate) use recipes::{RecipeBook, update_recipes};

pub use hud::{Hud, Sidebar};
