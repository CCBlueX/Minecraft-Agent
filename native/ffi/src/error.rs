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

use crate::aim_control::Shot;
use crate::memory::write;
use minecraft_agent::world::{RegistryError, SectionError, ShapeError};
use std::any::Any;
use std::cell::RefCell;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::str::Utf8Error;

thread_local! {
    static LAST: RefCell<String> = const { RefCell::new(String::new()) };
}

/// @agent claude-opus-5-6
#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("the pointer for {0} is null or not aligned")]
    Pointer(&'static str),
    #[error("{value} is no {what}")]
    Value { what: &'static str, value: i64 },
    #[error("nothing flies like {0:?}")]
    Shot(Shot),
    #[error("the shapes name more numbers than there are")]
    Shapes,
    #[error("part of the {0} is missing")]
    Range(&'static str),
    #[error("there are {names} names for {things} {what}")]
    Names {
        what: &'static str,
        names: usize,
        things: usize,
    },
    #[error(transparent)]
    Text(#[from] Utf8Error),
    #[error(transparent)]
    Registry(#[from] RegistryError),
    #[error(transparent)]
    Shape(#[from] ShapeError),
    #[error(transparent)]
    Section(#[from] SectionError),
    #[error("panicked: {0}")]
    Panic(String),
}

impl Error {
    fn status(&self) -> i32 {
        match self {
            Self::Pointer(_) => -1,
            Self::Panic(_) => -3,
            _ => -2,
        }
    }
}

/// @agent claude-opus-5-6
pub fn guard(run: impl FnOnce() -> Result<i32, Error>) -> i32 {
    let result = catch_unwind(AssertUnwindSafe(run))
        .unwrap_or_else(|panic| Err(Error::Panic(message(&*panic))));
    result.unwrap_or_else(|error| {
        LAST.set(error.to_string());
        error.status()
    })
}

/// @agent claude-opus-5-6
fn message(panic: &(dyn Any + Send)) -> String {
    match (panic.downcast_ref::<&str>(), panic.downcast_ref::<String>()) {
        (Some(text), _) => (*text).to_owned(),
        (_, Some(text)) => text.clone(),
        _ => "no message".to_owned(),
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_last_error(buffer: *mut u8, capacity: u32) -> i32 {
    guard(|| {
        let text = LAST.with_borrow(String::clone);
        unsafe { write(&text, buffer, capacity) }
    })
}
