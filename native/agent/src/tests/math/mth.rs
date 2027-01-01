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

use crate::math::{DVec3, ceil, floor, normalize};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(1.5, 1, 2)]
#[case(-1.5, -2, -1)]
#[case(-2.0, -2, -2)]
#[case(-0.0, 0, 0)]
#[case(f64::NEG_INFINITY, i32::MIN, i32::MIN)]
#[case(f64::INFINITY, i32::MAX, i32::MAX)]
fn rounds_to_whole_blocks(#[case] value: f64, #[case] below: i32, #[case] above: i32) {
    assert_eq!((floor(value), ceil(value)), (below, above));
}

/// @agent claude-opus-5-6
#[test]
fn normalizes_by_division() {
    let vector = DVec3::new(0.1, 0.0, 0.7);
    let length = vector.length();
    assert_eq!(
        normalize(vector),
        DVec3::new(0.1 / length, 0.0, 0.7 / length)
    );
    assert_eq!(normalize(DVec3::splat(1.0E-6)), DVec3::ZERO);
}
