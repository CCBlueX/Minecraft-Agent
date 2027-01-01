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

use crate::body::paced;

#[test]
fn paces_like_the_server() {
    let cases = [
        ("dry", 0.5, 0.1, 0.1, 5.0, 0.5),
        ("done", 0.95, 0.1, 0.1, 9.0, 0.95),
        ("in water", 0.5, 0.1, 0.02, 5.0, 0.42),
        ("done in the air", 0.99, 0.02, 0.02, 10.0, 0.97),
        ("too short", 0.5, 0.5, 0.5, 1.0, 0.49),
    ];
    for (name, progress, added, actual, ticks, expected) in cases {
        let paced = paced(progress, added, actual, ticks);
        assert!((paced - expected).abs() < 1.0E-5, "{name}: {paced}");
    }
}
