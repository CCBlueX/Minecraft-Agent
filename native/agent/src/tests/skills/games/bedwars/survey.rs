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

use crate::math::{BlockPos, DVec3};
use crate::skills::games::bedwars::{Claim, claim_beds, islands};

const ISLAND: DVec3 = DVec3::new(-42.0, 72.0, -110.0);
const OWN: BlockPos = BlockPos::new(-42, 70, -96);
const PINK: BlockPos = BlockPos::new(90, 70, 47);

/// @agent claude-opus-5-6
fn claim(color: &str, near: Option<DVec3>, bed: Option<BlockPos>) -> Claim<'_> {
    Claim { color, near, bed }
}

/// @agent claude-opus-5-6
fn red() -> Vec<(BlockPos, String)> {
    let beds = [
        BlockPos::new(-91, 70, -47),
        PINK,
        OWN,
        BlockPos::new(42, 70, 95),
    ];
    beds.map(|bed| (bed, "red".to_owned())).into()
}

/// @agent claude-opus-5-6
#[test]
fn the_own_bed_is_the_one_by_the_spawn_when_every_bed_is_red() {
    for color in ["green", "red"] {
        let claimed = claim_beds(&red(), &[claim(color, Some(ISLAND), None)], 0);
        assert_eq!(claimed, [Some(OWN)]);
    }
}

/// @agent claude-opus-5-6
#[test]
fn others_get_the_bed_by_their_players_but_never_the_own_one() {
    let claims = [
        claim("blue", Some(DVec3::new(-42.0, 71.0, -93.0)), None),
        claim("pink", Some(DVec3::new(88.0, 71.0, 50.0)), None),
        claim("green", Some(ISLAND), None),
        claim("aqua", None, None),
    ];
    let claimed = claim_beds(&red(), &claims, 2);
    assert_eq!(claimed, [None, Some(PINK), Some(OWN), None]);
}

/// @agent claude-opus-5-6
#[test]
fn a_claimed_bed_stays_when_the_team_walks_off() {
    let claimed = claim_beds(&red(), &[claim("pink", None, Some(PINK))], 0);
    assert_eq!(claimed, [Some(PINK)]);
}

/// @agent claude-opus-5-6
#[test]
fn colors_count_more_than_places() {
    let (near, far) = (BlockPos::new(0, 70, 5), BlockPos::new(0, 70, 40));
    let beds = [(near, "red".to_owned()), (far, "lime".to_owned())];
    let claimed = claim_beds(&beds, &[claim("green", Some(DVec3::Y * 71.0), None)], 0);
    assert_eq!(claimed, [Some(far)]);
}

/// @agent claude-opus-5-6
#[test]
fn unknown_islands_are_looked_for_around_the_middle() {
    let own = DVec3::new(-30.0, 60.0, 0.0);
    let all = islands(own, DVec3::ZERO, 4, &[own]);
    assert_eq!(all.len(), 3);
    assert!(
        all.iter()
            .all(|island| (island.with_y(0.0).length() - 30.0).abs() < 1e-9)
    );
    assert!(all.iter().all(|island| island.y == 60.0));
    let known = [own, DVec3::new(29.0, 60.0, 2.0)];
    assert_eq!(islands(own, DVec3::ZERO, 4, &known).len(), 2);
}
