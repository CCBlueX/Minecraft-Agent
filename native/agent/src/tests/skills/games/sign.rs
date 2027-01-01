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

use crate::skills::Screen;
use crate::skills::games::{Meaning, Outcome, Place, Referee, Round, RoundState, Signs, captured};

/// @agent claude-opus-5-6
fn signs() -> Signs {
    Signs::new([
        (Meaning::Countdown, Place::Title, "{}"),
        (Meaning::Countdown, Place::Chat, "Starting in {}s"),
        (Meaning::Lobby, Place::Chat, "Start cancelled"),
        (Meaning::Started, Place::Title, "Fight!"),
        (Meaning::Won, Place::Chat, "{me} wins the round"),
        (Meaning::Lost, Place::Chat, "{} wins the round"),
        (Meaning::RefillsIn, Place::Sidebar, "Refill {}"),
        (Meaning::Refilled, Place::Chat, "The chests are full again"),
        (Meaning::Doom, Place::Title, "Sudden death"),
    ])
}

/// @agent claude-opus-5-6
fn title(text: &str) -> Screen {
    Screen {
        title: text.into(),
        ..Screen::default()
    }
}

/// @agent claude-opus-5-6
fn chat(text: &str) -> Screen {
    Screen {
        chat: vec![text.into()],
        ..Screen::default()
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_round_runs_from_the_lobby_to_its_result() {
    let (mut signs, mut round) = (signs(), Round::default());
    let mut watch = |screen: &Screen, round: &mut Round| signs.watch("Me", screen, round);
    watch(&Screen::default(), &mut round);
    watch(&chat("Starting in 10s"), &mut round);
    assert_eq!(round.state, RoundState::Countdown);
    assert_eq!(round.countdown, Some(10));
    watch(&chat("Start cancelled"), &mut round);
    assert_eq!(round.state, RoundState::Lobby);
    watch(&title("3"), &mut round);
    assert_eq!(round.countdown, Some(3));
    watch(&title("Fight!"), &mut round);
    assert_eq!(round.state, RoundState::Playing);
    watch(&title("2"), &mut round);
    assert_eq!(round.state, RoundState::Playing);
    watch(&chat("Me wins the round"), &mut round);
    assert_eq!(round.state, RoundState::Ended);
    assert_eq!(round.outcome, Some(Outcome::Won));
}

/// @agent claude-opus-5-6
#[test]
fn a_title_of_the_last_round_says_nothing() {
    let (mut signs, mut round) = (signs(), Round::default());
    signs.watch("Me", &title("Fight!"), &mut round);
    signs.watch("Me", &title("Fight!"), &mut round);
    assert_eq!(round.state, RoundState::Lobby);
}

/// @agent claude-opus-5-6
#[test]
fn refills_are_counted_once_and_timed() {
    let (mut signs, mut round) = (signs(), Round::default());
    let mut screen = chat("The chests are full again");
    screen.sidebar = vec!["Refill 1:20".into()];
    signs.watch("Me", &screen, &mut round);
    screen.chat.clear();
    signs.watch("Me", &screen, &mut round);
    assert_eq!((round.refills, round.seconds_to_refill), (1, Some(80)));
}

/// @agent claude-opus-5-6
#[test]
fn patterns_capture_what_stands_between() {
    assert_eq!(captured("{} vs {}", "A vs B"), Some(vec!["A", "B"]));
    assert_eq!(captured("Fight!", "Fight! Now"), None);
    assert_eq!(captured("{} wins", "wins"), None);
}
