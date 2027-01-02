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

use crate::SharedWorld;
use crate::blocks::Blocks;
use crate::tests::blocks::tagged;
use crate::tests::body::play::{FLOOR, Play};
use crate::world::{Dimension, Sky};
use azalea::block::BlockState;
use azalea::core::identifier::Identifier;
use azalea::protocol::packets::game::c_game_event::EventType;
use azalea::protocol::packets::game::c_set_time::ClockState;
use azalea::protocol::packets::game::{
    ClientboundGameEvent, ClientboundGamePacket, ClientboundInitializeBorder, ClientboundRespawn,
    ClientboundSetBorderSize, ClientboundSetTime, ClientboundUpdateTags,
};
use azalea::registry::Registry;
use azalea::registry::builtin;
use azalea::registry::data::{Biome, DimensionKind, Timeline, WorldClock};
use azalea::registry::holder::Registries;
use azalea::registry::holder::default::{VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS, VANILLA_TAGS};
use azalea::registry::holder::tags::untyped::elements::UntypedTagElements;
use azalea::registry::holder::tags::{TagContents, Tags};
use azalea::registry::tags::{blocks as tags, items};
use azalea::test_utils::simulation::make_basic_login_packet;
use azalea::world::biome_id::BiomeId;
use minecraft_agent::math::BlockPos;
use minecraft_agent::tick::wait_ticks;
use minecraft_agent::world::{BlockKind, Environment};
use rstest::rstest;
use simdnbt::Mutf8String;
use simdnbt::owned::{NbtCompound, NbtList, NbtTag};
use std::sync::Arc;

const SKY_LIGHT_LEVEL: &str = "minecraft:gameplay/sky_light_level";
const WATER_EVAPORATES: &str = "minecraft:gameplay/water_evaporates";

/// @agent claude-opus-5-6
fn registries() -> Registries {
    Registries {
        contents: VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS.clone(),
        tags: VANILLA_TAGS.clone(),
    }
}

/// @agent claude-opus-5-6
fn dimension(
    kind: &DimensionKind,
    sent: Option<&NbtCompound>,
    registries: &Registries,
) -> Dimension {
    Dimension::new(kind, sent, registries, &VANILLA_TAGS)
}

/// @agent claude-opus-5-6
fn at(ticks: u64) -> ClientboundSetTime {
    let clock = ClockState {
        total_ticks: ticks,
        partial_tick: 0.0,
        rate: 1.0,
    };
    ClientboundSetTime {
        game_time: 1000,
        clock_updates: [(WorldClock::Overworld, clock)].into_iter().collect(),
    }
}

/// @agent claude-opus-5-6
fn sky(ticks: u64, rain: f32, thunder: f32) -> Sky {
    let mut sky = Sky::default();
    sky.set_time(&at(ticks));
    for (event, param) in [
        (EventType::RainLevelChange, rain),
        (EventType::ThunderLevelChange, thunder),
    ] {
        sky.change_weather(&ClientboundGameEvent { event, param });
    }
    sky
}

/// @agent claude-opus-5-6
#[rstest]
#[case(DimensionKind::Overworld, false, [true, false, false], 24_000)]
#[case(DimensionKind::TheNether, true, [false, true, true], 0)]
#[case(DimensionKind::TheEnd, false, [false, false, false], 0)]
fn the_games_own_dimensions_need_no_attributes(
    #[case] kind: DimensionKind,
    #[case] has_fast_lava: bool,
    #[case] expected: [bool; 3],
    #[case] day_ticks: u32,
) {
    let [can_sleep, respawn_anchor_works, water_evaporates] = expected;
    let dimension = dimension(&kind, None, &registries());
    assert_eq!(dimension.has_fast_lava, has_fast_lava);
    let environment = Environment {
        is_dark_outside: false,
        can_sleep,
        respawn_anchor_works,
        water_evaporates,
        day_ticks,
    };
    assert_eq!(
        dimension.environment(&sky(6000, 0.0, 0.0), || None),
        environment
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case(DimensionKind::Overworld, 1)]
#[case(DimensionKind::TheNether, 0)]
fn what_the_server_sends_counts_more_than_the_name(#[case] kind: DimensionKind, #[case] value: i8) {
    let sent = NbtCompound::from_values(vec![
        (WATER_EVAPORATES.into(), value.into()),
        ("minecraft:gameplay/fast_lava".into(), value.into()),
    ]);
    let dimension = dimension(&kind, Some(&sent), &registries());
    let environment = dimension.environment(&Sky::default(), || None);
    assert_eq!(environment.water_evaporates, value != 0);
    assert_eq!(dimension.has_fast_lava, value != 0);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(DimensionKind::Overworld, 6000, 0.0, 0.0, false)]
#[case(DimensionKind::Overworld, 12_522, 0.0, 0.0, false)]
#[case(DimensionKind::Overworld, 12_523, 0.0, 0.0, true)]
#[case(DimensionKind::Overworld, 24_000 + 18_000, 0.0, 0.0, true)]
#[case(DimensionKind::Overworld, 24_000, 0.0, 0.0, false)]
#[case(DimensionKind::Overworld, 6000, 1.0, 0.0, false)]
#[case(DimensionKind::Overworld, 6000, 1.0, 1.0, true)]
#[case(DimensionKind::Overworld, 6000, 0.0, 1.0, false)]
#[case(DimensionKind::TheNether, 18_000, 0.0, 0.0, false)]
#[case(DimensionKind::TheEnd, 18_000, 1.0, 1.0, false)]
fn night_falls_as_in_the_game(
    #[case] kind: DimensionKind,
    #[case] ticks: u64,
    #[case] rain: f32,
    #[case] thunder: f32,
    #[case] is_dark: bool,
) {
    let dimension = dimension(&kind, None, &registries());
    let environment = dimension.environment(&sky(ticks, rain, thunder), || None);
    assert_eq!(environment.is_dark_outside, is_dark);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0, 1000 + 522, false)]
#[case(0, 1000 + 523, true)]
#[case(600, 1000 + 522, false)]
#[case(600, 1000 + 523, true)]
fn the_clocks_follow_the_game_time(
    #[case] ticks: u32,
    #[case] game_time: u64,
    #[case] is_dark: bool,
) {
    let dimension = dimension(&DimensionKind::Overworld, None, &registries());
    let mut sky = sky(12_000, 0.0, 0.0);
    (0..ticks).for_each(|_| sky.tick());
    sky.set_time(&ClientboundSetTime {
        game_time,
        clock_updates: Default::default(),
    });
    let environment = dimension.environment(&sky, || None);
    assert_eq!(environment.is_dark_outside, is_dark);
}

/// @agent claude-opus-5-6
#[test]
fn nobody_sleeps_where_the_time_stands_still() {
    let mut registries = registries();
    let types = &mut registries.contents.dimension_type.map;
    let overworld = types.get_mut(&Identifier::from(DimensionKind::Overworld));
    overworld.expect("a dimension").has_fixed_time = true;
    let dimension = dimension(&DimensionKind::Overworld, None, &registries);
    let environment = dimension.environment(&sky(18_000, 0.0, 0.0), || None);
    assert!(!environment.can_sleep && !environment.is_dark_outside);
}

/// @agent claude-opus-5-6
fn day_of(ticks: i32, track: Vec<(Mutf8String, NbtTag)>, keyframes: &[(i32, NbtTag)]) -> NbtTag {
    let keyframes = keyframes.iter().map(|(ticks, value)| {
        NbtCompound::from_values(vec![
            ("ticks".into(), (*ticks).into()),
            ("value".into(), value.clone()),
        ])
    });
    let keyframes = NbtTag::List(NbtList::Compound(keyframes.collect()));
    let mut track = NbtCompound::from_values(track);
    track.insert("keyframes", keyframes);
    let tracks = NbtCompound::from_values(vec![(SKY_LIGHT_LEVEL.into(), track.into())]);
    let timeline = NbtCompound::from_values(vec![
        ("clock".into(), "minecraft:overworld".into()),
        ("period_ticks".into(), ticks.into()),
        ("tracks".into(), tracks.into()),
    ]);
    timeline.into()
}

/// @agent claude-opus-5-6
#[rstest]
#[case("linear", "override", 100, true)]
#[case("linear", "override", 249, true)]
#[case("linear", "override", 600, false)]
#[case("linear", "override", 1100, true)]
#[case("constant", "override", 499, true)]
#[case("linear", "override", 499, false)]
#[case("linear", "maximum", 100, false)]
#[case("linear", "subtract", 600, true)]
fn a_server_has_days_of_its_own(
    #[case] ease: &str,
    #[case] modifier: &str,
    #[case] ticks: u64,
    #[case] is_dark: bool,
) {
    let track = vec![
        ("ease".into(), ease.into()),
        ("modifier".into(), modifier.into()),
    ];
    let day = day_of(
        1000,
        track,
        &[(0, 2.0), (200, 2.0), (500, 15.0), (999, 15.0)].map(|(at, level)| (at, level.into())),
    );
    assert_eq!(is_dark_on(day, ticks), is_dark);
}

/// @agent claude-opus-5-6
fn is_dark_on(day: NbtTag, ticks: u64) -> bool {
    let mut registries = registries();
    let name = Identifier::from(Timeline::Day);
    registries
        .contents
        .append(Timeline::NAME, vec![(name, Some(day))]);
    let dimension = dimension(&DimensionKind::Overworld, None, &registries);
    let environment = dimension.environment(&sky(ticks, 0.0, 0.0), || None);
    environment.is_dark_outside
}

/// @agent claude-opus-5-6
#[test]
fn a_night_can_fade_in() {
    let shade = |alpha: f32| {
        let values = vec![("value".into(), 2.0.into()), ("alpha".into(), alpha.into())];
        NbtTag::from(NbtCompound::from_values(values))
    };
    let track = vec![("modifier".into(), "alpha_blend".into())];
    let day = day_of(1000, track, &[(0, shade(1.0)), (500, shade(0.0))]);
    let is_dark = [0, 100, 450, 500, 950].map(|ticks| is_dark_on(day.clone(), ticks));
    assert_eq!(is_dark, [true, true, false, false, true]);
}

/// @agent claude-opus-5-6
#[test]
fn a_dimension_without_timelines_has_no_night() {
    let none = TagContents::default();
    let is_dark = [&*VANILLA_TAGS, &none].map(|tags| {
        let dimension = Dimension::new(&DimensionKind::Overworld, None, &registries(), tags);
        let environment = dimension.environment(&sky(18_000, 0.0, 0.0), || None);
        environment.is_dark_outside
    });
    assert_eq!(is_dark, [true, false]);
}

/// @agent claude-opus-5-6
#[rstest]
#[case("or", 1, true)]
#[case("or", 0, false)]
#[case("and", 1, false)]
#[case("nand", 1, true)]
#[case("nor", 0, true)]
#[case("nor", 1, false)]
#[case("xor", 1, true)]
#[case("xnor", 0, true)]
fn an_attribute_changes_the_one_below(
    #[case] modifier: &str,
    #[case] argument: i8,
    #[case] evaporates: bool,
) {
    let entry = NbtCompound::from_values(vec![
        ("modifier".into(), modifier.into()),
        ("argument".into(), argument.into()),
    ]);
    let sent = NbtCompound::from_values(vec![(WATER_EVAPORATES.into(), entry.into())]);
    let dimension = dimension(&DimensionKind::Overworld, Some(&sent), &registries());
    let environment = dimension.environment(&Sky::default(), || None);
    assert_eq!(environment.water_evaporates, evaporates);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(DimensionKind::Overworld, 1, [false, true])]
#[case(DimensionKind::TheNether, 0, [true, false])]
fn a_biome_has_its_own_water(
    #[case] kind: DimensionKind,
    #[case] value: i8,
    #[case] expected: [bool; 2],
) {
    let mut registries = registries();
    let biomes = &registries.contents.extra[&Biome::NAME].map;
    let plains = Identifier::from(Biome::Plains);
    let desert = Identifier::from(Biome::Desert);
    let ids = [&plains, &desert].map(|name| biomes.get_index_of(name).map(|id| id as u32));
    let attributes = NbtCompound::from_values(vec![(WATER_EVAPORATES.into(), value.into())]);
    let biome = NbtCompound::from_values(vec![("attributes".into(), attributes.into())]);
    registries
        .contents
        .append(Biome::NAME, vec![(desert, Some(biome.into()))]);
    let dimension = dimension(&kind, None, &registries);
    let evaporates = ids.map(|id| {
        let environment = dimension.environment(&Sky::default(), || id.map(BiomeId));
        environment.water_evaporates
    });
    assert_eq!(evaporates, expected);
}

/// @agent claude-opus-5-6
fn environment(play: &mut Play) -> Environment {
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    play.agent().read(|body| body.environment())
}

/// @agent claude-opus-5-6
#[test]
fn new_tags_change_the_blocks_around_a_bot() {
    let mut play = Play::new();
    let climbs = |play: &Play| {
        let bot = play.simulation.entity;
        let world = play.simulation.app.world().get::<SharedWorld>(bot);
        let world = world.expect("a world").0.read();
        let floor = world.state_id(BlockPos::new(8, FLOOR, 8));
        let block = world.registry().block(floor);
        (floor, block.is(BlockKind::Climbable))
    };
    let bedrock = u32::from(BlockState::from(builtin::BlockKind::Bedrock)) as u16;
    assert_eq!(climbs(&play), (bedrock, false));
    let shared = |play: &Play| play.simulation.component::<SharedWorld>().0;
    let (known, revision) = (shared(&play), shared(&play).read().revision());
    let tags = tagged(&[(tags::CLIMBABLE, builtin::BlockKind::Bedrock)]);
    let packet = ClientboundGamePacket::UpdateTags(ClientboundUpdateTags { tags });
    play.simulation.receive_packet(packet);
    play.ticks(2);
    assert_eq!(climbs(&play), (bedrock, true));
    assert!(Arc::ptr_eq(&known, &shared(&play)));
    assert!(known.read().revision() > revision);
    assert!(environment(&mut play).can_sleep);
}

/// @agent claude-opus-5-6
#[test]
fn tags_left_out_of_a_packet_stay() {
    let mut play = Play::new();
    let climbable = UntypedTagElements::new_from_typed(vec![builtin::BlockKind::Bedrock]);
    let climbable = Tags::new([(tags::CLIMBABLE.erase_type().clone(), climbable)].into());
    let tags = TagContents::new(vec![(builtin::BlockKind::NAME, climbable)]);
    let packet = ClientboundGamePacket::UpdateTags(ClientboundUpdateTags { tags });
    play.simulation.receive_packet(packet);
    play.ticks(2);
    let blocks = play.simulation.component::<Blocks>();
    let climbed = &blocks.tags[tags::CLIMBABLE];
    assert!(climbed.contains(&builtin::BlockKind::Bedrock));
    assert!(!climbed.contains(&builtin::BlockKind::Ladder));
    assert!(!blocks.tags[tags::MINEABLE_PICKAXE].contains(&builtin::BlockKind::Stone));
    assert_eq!(blocks.tags[items::PLANKS], VANILLA_TAGS[items::PLANKS]);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_knows_the_dimension_it_is_in() {
    let mut play = Play::new();
    assert!(environment(&mut play).can_sleep);
    let login = make_basic_login_packet(DimensionKind::TheNether, "the_nether".into());
    play.simulation.receive_packet(ClientboundRespawn {
        common: login.common,
        data_to_keep: 0,
    });
    play.ticks(1);
    play.stand_on_floor();
    let nether = environment(&mut play);
    assert!(nether.respawn_anchor_works && !nether.can_sleep);
    assert!(!nether.water_evaporates);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1.0, 24_000)]
#[case(2.0, 12_000)]
#[case(0.0, 0)]
fn a_day_is_as_long_as_its_clock_says(#[case] rate: f32, #[case] day_ticks: u32) {
    let dimension = dimension(&DimensionKind::Overworld, None, &registries());
    let mut sky = Sky::default();
    let mut packet = at(6000);
    for clock in packet.clock_updates.values_mut() {
        clock.rate = rate;
    }
    sky.set_time(&packet);
    assert_eq!(dimension.environment(&sky, || None).day_ticks, day_ticks);
}

/// @agent claude-opus-5-6
#[test]
fn the_border_moves_with_the_ticks() {
    let mut play = Play::new();
    let mut border_after = |new_absolute_max_size, ticks| {
        play.simulation.receive_packet(ClientboundInitializeBorder {
            new_center_x: 0.0,
            new_center_z: 0.0,
            old_size: 200.0,
            new_size: 100.0,
            lerp_time: 50,
            new_absolute_max_size,
            warning_blocks: 5,
            warning_time: 15,
        });
        play.ticks(ticks);
        let world = play.simulation.component::<SharedWorld>();
        let border = world.0.read().border;
        (border.min_x, border.max_z)
    };
    let (min, max) = border_after(1000, 25);
    assert!((-77.0..=-73.0).contains(&min) && max == -min, "{min}");
    assert_eq!(border_after(1000, 55), (-50.0, 50.0));
    assert_eq!(border_after(30, 55), (-30.0, 30.0));
}

/// @agent claude-opus-5-6
#[test]
fn border_packets_of_one_frame_add_up() {
    let mut play = Play::new();
    let border = ClientboundInitializeBorder {
        new_center_x: 5000.0,
        new_center_z: 0.0,
        old_size: 200.0,
        new_size: 200.0,
        lerp_time: 0,
        new_absolute_max_size: 29_999_984,
        warning_blocks: 5,
        warning_time: 15,
    };
    play.receive_at_once([
        ClientboundGamePacket::InitializeBorder(border),
        ClientboundGamePacket::SetBorderSize(ClientboundSetBorderSize { size: 50.0 }),
    ]);
    play.ticks(1);
    let world = play.simulation.component::<SharedWorld>();
    let border = world.0.read().border;
    assert_eq!((border.min_x, border.max_x), (4975.0, 5025.0));
}
