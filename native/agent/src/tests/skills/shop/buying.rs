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

use crate::math::DVec3;
use crate::skills::Obstacle;
use crate::skills::shop::{Currency, Offer, Shelf};
use crate::tests::skills::puppet::{Theater, ZOMBIE};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case::with_iron(10, Ok(()), 16)]
#[case::without(3, Err(Obstacle::Missing("iron_ingot".into())), 0)]
fn an_offer_is_bought_from_its_page(
    #[case] iron: u32,
    #[case] end: Result<(), Obstacle>,
    #[case] wool: u32,
) {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "iron_ingot", iron)]);
    theater.puppet(|puppet| {
        puppet.meet(ZOMBIE, DVec3::new(4.5, 11.0, 0.5));
        puppet.stall = Some((1, 20));
    });
    let offer = Offer::item("white_wool", 16, Currency::Iron, 4).on(Shelf::Slot {
        page: Some(1),
        slot: 20,
    });
    let done = theater.play(300, |agent| async move { agent.buy(&offer, &1).await });
    assert_eq!(done, end);
    assert_eq!(theater.count("white_wool"), wool);
    assert!(theater.puppet(|puppet| !puppet.menu.is_open()));
}
