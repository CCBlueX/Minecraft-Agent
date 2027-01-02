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

use simdnbt::Mutf8Str;
use simdnbt::owned::NbtTag;

/// How an environment attribute changes the value below it. Flags are 0 and 1.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Modifier {
    Override,
    Add,
    Subtract,
    Multiply,
    Minimum,
    Maximum,
    And,
    Nand,
    Or,
    Nor,
    Xor,
    Xnor,
}

/// What a modifier takes: a value and, blended, how much of it shows.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Argument {
    value: f32,
    alpha: f32,
}

impl Argument {
    pub fn read(tag: &NbtTag) -> Option<Self> {
        let Some(full) = tag.compound() else {
            return Some(Self {
                value: number(tag)? as f32,
                alpha: 1.0,
            });
        };
        Some(Self {
            value: number(full.get("value")?)? as f32,
            alpha: full.get("alpha").map_or(Some(1.0), number)? as f32,
        })
    }

    pub fn lerp(self, to: Self, share: f32) -> Self {
        Self {
            value: self.value + (to.value - self.value) * share,
            alpha: self.alpha + (to.alpha - self.alpha) * share,
        }
    }
}

impl Modifier {
    pub fn named(name: &Mutf8Str) -> Self {
        match &*name.to_str() {
            "add" => Self::Add,
            "subtract" => Self::Subtract,
            "multiply" => Self::Multiply,
            "minimum" => Self::Minimum,
            "maximum" => Self::Maximum,
            "and" => Self::And,
            "nand" => Self::Nand,
            "or" => Self::Or,
            "nor" => Self::Nor,
            "xor" => Self::Xor,
            "xnor" => Self::Xnor,
            _ => Self::Override,
        }
    }

    pub fn apply(self, below: f32, argument: Argument) -> f32 {
        let Argument {
            value: argument,
            alpha,
        } = argument;
        match self {
            Self::Override => argument * alpha + below * (1.0 - alpha),
            Self::Add => below + argument,
            Self::Subtract => below - argument,
            Self::Multiply | Self::And => below * argument,
            Self::Nand => 1.0 - below * argument,
            Self::Minimum => below.min(argument),
            Self::Maximum | Self::Or => below.max(argument),
            Self::Nor => 1.0 - below.max(argument),
            Self::Xor => (below - argument).abs(),
            Self::Xnor => 1.0 - (below - argument).abs(),
        }
    }
}

/// An attribute as a dimension type or a biome has it: a value, or a modifier and its argument.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Entry {
    modifier: Modifier,
    argument: Argument,
}

impl Entry {
    pub fn read(tag: &NbtTag) -> Option<Self> {
        let Some(full) = tag.compound() else {
            return Some(Self {
                modifier: Modifier::Override,
                argument: Argument::read(tag)?,
            });
        };
        Some(Self {
            modifier: Modifier::named(full.get("modifier")?.string()?),
            argument: Argument::read(full.get("argument")?)?,
        })
    }

    pub fn apply(self, below: f32) -> f32 {
        self.modifier.apply(below, self.argument)
    }
}

/// @agent claude-opus-5-6
pub(super) fn number(tag: &NbtTag) -> Option<f64> {
    let whole = tag.long().or(tag.int().map(i64::from));
    let whole = whole.or(tag.byte().map(i64::from));
    let value = tag.double().or(tag.float().map(f64::from));
    value.or(whole.map(|value| value as f64))
}
