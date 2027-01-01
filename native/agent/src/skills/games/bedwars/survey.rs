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
use crate::skills::games::way::across;
use std::f64::consts::TAU;
use std::iter;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Claim<'a> {
    pub color: &'a str,
    pub near: Option<DVec3>,
    pub bed: Option<BlockPos>,
}

/// @agent claude-opus-5-6
fn is_color(team: &str, bed: &str) -> bool {
    let same = [["lime", "green"], ["cyan", "light_blue"]];
    let is_alike = |pair: &[&str; 2]| pair.contains(&team) && pair.contains(&bed);
    team == bed || same.iter().any(is_alike)
}

/// @agent claude-opus-5-6
fn distance(bed: BlockPos, near: Option<DVec3>) -> f64 {
    near.map_or(0.0, |near| near.distance(bed.as_dvec3() + 0.5))
}

/// @agent claude-opus-5-6
pub(crate) fn claim_beds(
    beds: &[(BlockPos, String)],
    claims: &[Claim<'_>],
    own: usize,
) -> Vec<Option<BlockPos>> {
    let has_colors = beds.windows(2).any(|pair| pair[0].1 != pair[1].1);
    let is_seen = |pos| beds.iter().any(|(bed, _)| *bed == pos);
    let kept = claims.iter().map(|claim| {
        let is_kept = |bed: &BlockPos| !has_colors || !is_seen(*bed);
        claim.bed.filter(is_kept)
    });
    let mut claimed: Vec<Option<BlockPos>> = kept.collect();
    let others = (0..claims.len()).filter(|team| *team != own);
    for team in iter::once(own).chain(others) {
        if claimed[team].is_some() {
            continue;
        }
        let Claim { color, near, .. } = claims[team];
        let free = beds.iter().filter(|(pos, bed)| {
            let fits = match has_colors {
                true => is_color(color, bed),
                false => near.is_some() && distance(*pos, near) <= 24.0,
            };
            fits && !claimed.contains(&Some(*pos))
        });
        let free = free.map(|(pos, _)| *pos);
        claimed[team] =
            free.min_by(|one, other| distance(*one, near).total_cmp(&distance(*other, near)));
    }
    claimed
}

/// @agent claude-opus-5-6
pub(crate) fn center_of(places: impl IntoIterator<Item = DVec3>) -> Option<DVec3> {
    let places: Vec<DVec3> = places.into_iter().collect();
    let sum: DVec3 = places.iter().sum();
    (!places.is_empty()).then(|| sum / places.len() as f64)
}

/// @agent claude-opus-5-6
pub(crate) fn islands(own: DVec3, middle: DVec3, teams: usize, known: &[DVec3]) -> Vec<DVec3> {
    let way = own - middle;
    let turned = (1..teams.max(2)).map(|step| {
        let (sin, cos) = (step as f64 * TAU / teams.max(2) as f64).sin_cos();
        let (x, z) = (way.x * cos - way.z * sin, way.x * sin + way.z * cos);
        DVec3::new(middle.x + x, own.y, middle.z + z)
    });
    let is_new = |island: &DVec3| known.iter().all(|known| across(known - island) >= 24.0);
    turned.filter(is_new).collect()
}
