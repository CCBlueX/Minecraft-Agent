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
use std::slice;

/// @agent claude-opus-5-6
pub unsafe fn array<'a, T>(
    pointer: *const T,
    count: u32,
    name: &'static str,
) -> Result<&'a [T], Error> {
    if count == 0 {
        return Ok(&[]);
    }
    if pointer.is_null() || !pointer.is_aligned() {
        return Err(Error::Pointer(name));
    }
    Ok(unsafe { slice::from_raw_parts(pointer, count as usize) })
}

/// @agent claude-opus-5-6
pub unsafe fn array_mut<'a, T>(
    pointer: *mut T,
    count: u32,
    name: &'static str,
) -> Result<&'a mut [T], Error> {
    if count == 0 {
        return Ok(&mut []);
    }
    if pointer.is_null() || !pointer.is_aligned() {
        return Err(Error::Pointer(name));
    }
    Ok(unsafe { slice::from_raw_parts_mut(pointer, count as usize) })
}

/// @agent claude-opus-5-6
pub unsafe fn get<'a, T>(pointer: *const T, name: &'static str) -> Result<&'a T, Error> {
    if !pointer.is_aligned() {
        return Err(Error::Pointer(name));
    }
    unsafe { pointer.as_ref() }.ok_or(Error::Pointer(name))
}

/// @agent claude-opus-5-6
pub unsafe fn get_mut<'a, T>(pointer: *mut T, name: &'static str) -> Result<&'a mut T, Error> {
    if !pointer.is_aligned() {
        return Err(Error::Pointer(name));
    }
    unsafe { pointer.as_mut() }.ok_or(Error::Pointer(name))
}

/// @agent claude-opus-5-6
pub unsafe fn write(text: &str, buffer: *mut u8, capacity: u32) -> Result<i32, Error> {
    let buffer = unsafe { array_mut(buffer, capacity, "the text") }?;
    let length = text.len().min(buffer.len());
    buffer[..length].copy_from_slice(&text.as_bytes()[..length]);
    Ok(text.len() as i32)
}

/// @agent claude-opus-5-6
pub unsafe fn free<T>(pointer: *mut T) -> i32 {
    guard(|| {
        if !pointer.is_null() {
            drop(unsafe { Box::from_raw(pointer) });
        }
        Ok(0)
    })
}
