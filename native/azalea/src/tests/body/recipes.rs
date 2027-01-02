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

use crate::blocks::{Blocks, registry};
use crate::body::{DestroySpeed, RecipeBook, catalog};
use crate::tests::body::play::Play;
use azalea::Identifier;
use azalea::protocol::common::recipe::{
    FurnaceRecipeDisplay, ItemSlotDisplay, RecipeDisplayData, ShapelessCraftingRecipeDisplay,
    SlotDisplayData,
};
use azalea::protocol::packets::game::c_recipe_book_add::{
    RecipeBookAddEntry, RecipeBookAddEntryFlags, RecipeDisplayEntry,
};
use azalea::protocol::packets::game::c_update_recipes::RecipePropertySet;
use azalea::protocol::packets::game::s_place_recipe::RecipeDisplayId;
use azalea::protocol::packets::game::{
    ClientboundGamePacket, ClientboundRecipeBookAdd, ClientboundUpdateRecipes,
};
use azalea::registry::builtin::{BlockKind, ItemKind, RecipeBookCategory};
use azalea::registry::data::DimensionKind;
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::untyped::elements::UntypedTagElements;
use azalea::registry::holder::tags::{TagContents, Tags};
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::MaxStackSize;
use azalea::registry::item::components::patch::DataComponentPatch;
use azalea::registry::item::template::ItemStackTemplate;
use azalea::registry::tags::items;
use azalea::test_utils::simulation::make_basic_login_packet;
use azalea::{block, registry::Registry};
use minecraft_agent::item::{self, Inventory, Item, MAIN, Offer, Recipe, Recipes};
use minecraft_agent::math::BlockPos;
use minecraft_agent::skills::{Obstacle, Resource, Sources, Step, Stock, fuel_ticks};
use rstest::rstest;
use std::collections::BTreeMap;
use std::sync::{Arc, LazyLock};

/// @agent claude-opus-5-6
fn item(name: &str) -> Item {
    let item = catalog().item(name);
    item.unwrap_or_else(|| panic!("{name} is no item"))
}

/// @agent claude-opus-5-6
fn parts(recipe: &Recipe) -> Vec<(String, u32)> {
    let ingredients = recipe.ingredients().into_iter();
    let ingredients = ingredients.map(|(items, count)| {
        let names = items.iter().map(|item| catalog().name(*item));
        (names.collect::<Vec<_>>().join("|"), count)
    });
    ingredients.collect()
}

/// @agent claude-opus-5-6
#[rstest]
#[case("stick", 4, 1, &[("planks", 2)])]
#[case("crafting_table", 1, 2, &[("planks", 4)])]
#[case("furnace", 1, 3, &[("cobblestone", 8)])]
#[case("torch", 4, 1, &[("coal", 1), ("stick", 1)])]
#[case("bread", 1, 3, &[("wheat", 3)])]
#[case("white_bed", 1, 3, &[("white_wool", 3), ("planks", 3)])]
#[case("shield", 1, 3, &[("planks", 6), ("iron_ingot", 1)])]
#[case("iron_pickaxe", 1, 3, &[("iron_ingot", 3), ("stick", 2)])]
#[case("diamond_chestplate", 1, 3, &[("diamond", 8)])]
#[case("blaze_powder", 2, 1, &[("blaze_rod", 1)])]
#[case("ender_eye", 1, 2, &[("ender_pearl", 1), ("blaze_powder", 1)])]
fn the_game_knows_how(
    #[case] name: &str,
    #[case] count: u32,
    #[case] width: usize,
    #[case] ingredients: &[(&str, u32)],
) {
    let recipes = RecipeBook::default().recipes;
    let is_same = |recipe: &&Recipe| {
        let parts = parts(recipe);
        let mut wanted = ingredients.iter();
        recipe.count == count
            && parts.len() == ingredients.len()
            && wanted.all(|(name, count)| {
                let mut parts = parts.iter();
                parts.any(|(names, other)| names.contains(name) && other == count)
            })
    };
    let found = recipes.of(item(name)).iter().find(is_same);
    let found = found.unwrap_or_else(|| panic!("{:?}", recipes.of(item(name))));
    assert_eq!(found.width, width);
}

/// @agent claude-opus-5-6
#[rstest]
#[case("raw_iron", "iron_ingot")]
#[case("sand", "glass")]
#[case("beef", "cooked_beef")]
#[case("oak_log", "charcoal")]
fn a_furnace_makes_it(#[case] input: &str, #[case] result: &str) {
    let recipes = RecipeBook::default().recipes;
    let smelting = recipes.smelted(item(input)).expect("a recipe");
    assert_eq!((smelting.result, smelting.ticks), (item(result), 200));
}

/// @agent claude-opus-5-6
#[test]
fn the_server_says_what_planks_are() {
    let planks = UntypedTagElements::new_from_typed(vec![ItemKind::Bamboo]);
    let mut tags = VANILLA_TAGS.clone();
    let own = Tags::new([(items::PLANKS.erase_type().clone(), planks)].into());
    tags.extend(TagContents::new(vec![(ItemKind::NAME, own)]));
    let mut book = RecipeBook::default();
    book.update(&Blocks::new(&tags).tags);
    let [table] = book.recipes.of(item("crafting_table")) else {
        panic!("a table has one recipe");
    };
    let [(planks, 4)] = &parts(table)[..] else {
        panic!("a table is four planks");
    };
    assert!(planks.ends_with("|bamboo"), "{planks}");
}

/// @agent claude-opus-5-6
fn slot(item: ItemKind) -> SlotDisplayData {
    SlotDisplayData::Item(ItemSlotDisplay { item })
}

/// @agent claude-opus-5-6
fn shown(displays: Vec<RecipeDisplayData>) -> ClientboundRecipeBookAdd {
    let entries = (0..).zip(displays).map(|(id, display)| RecipeBookAddEntry {
        contents: RecipeDisplayEntry {
            id: RecipeDisplayId { id },
            display,
            group: 0,
            category: RecipeBookCategory::CraftingMisc,
            crafting_requirements: None,
        },
        flags: RecipeBookAddEntryFlags {
            notification: false,
            highlight: false,
        },
    });
    ClientboundRecipeBookAdd {
        entries: entries.collect(),
        replace: true,
    }
}

/// @agent claude-opus-5-6
fn bread(wheat: usize, count: i32, component_patch: DataComponentPatch) -> RecipeDisplayData {
    RecipeDisplayData::CraftingShapeless(ShapelessCraftingRecipeDisplay {
        ingredients: vec![slot(ItemKind::Wheat); wheat],
        result: SlotDisplayData::ItemStack(ItemStackTemplate {
            kind: ItemKind::Bread,
            count,
            component_patch,
        }),
        crafting_station: slot(ItemKind::CraftingTable),
    })
}

/// @agent claude-opus-5-6
#[test]
fn the_recipe_book_shows_what_the_server_changed() {
    let tags = Blocks::default().tags;
    let mut book = RecipeBook::default();
    let vanilla = Arc::clone(&book.recipes);
    let charcoal = RecipeDisplayData::Furnace(FurnaceRecipeDisplay {
        ingredient: slot(ItemKind::Stick),
        fuel: SlotDisplayData::AnyFuel,
        result: SlotDisplayData::ItemStack(ItemStackTemplate {
            kind: ItemKind::Charcoal,
            count: 2,
            component_patch: DataComponentPatch::new(),
        }),
        crafting_station: slot(ItemKind::Furnace),
        duration: 50,
        experience: 0.0,
    });
    let bread = bread(3, 2, DataComponentPatch::new());
    book.show(&shown(vec![bread, charcoal]), &tags);
    let [own, known] = book.recipes.of(item("bread")) else {
        panic!("the server adds one recipe");
    };
    assert_eq!((own.count, own.width, own.cells.len()), (2, 2, 4));
    assert!(!own.needs_table());
    assert_eq!([known], [&vanilla.of(item("bread"))[0]]);
    let smelting = book.recipes.smelted(item("stick")).expect("a recipe");
    assert_eq!((smelting.result, smelting.count), (item("charcoal"), 2));
    assert_eq!(smelting.ticks, 50);
    assert_eq!(book.recipes.of(item("stick")), vanilla.of(item("stick")));
    book.hide(&[RecipeDisplayId { id: 1 }], &tags);
    assert!(book.recipes.smelted(item("stick")).is_none());
    assert_eq!(book.recipes.of(item("bread")).len(), 2);
    book.hide(&[RecipeDisplayId { id: 0 }], &tags);
    assert!(Arc::ptr_eq(&book.recipes, &vanilla));
}

/// @agent claude-opus-5-6
#[rstest]
#[case("furnace_input", &[ItemKind::RawIron, ItemKind::Stick], [true, false])]
#[case("furnace_input", &[], [true, true])]
#[case("smoker_input", &[ItemKind::Beef], [true, true])]
fn the_server_says_what_a_furnace_takes(
    #[case] name: &str,
    #[case] items: &[ItemKind],
    #[case] expected: [bool; 2],
) {
    let set = RecipePropertySet {
        items: items.to_vec(),
    };
    let packet = ClientboundUpdateRecipes {
        item_sets: [(Identifier::from(name), set)].into(),
        stonecutter_recipes: Vec::new(),
    };
    let tags = Blocks::default().tags;
    let mut book = RecipeBook::default();
    let vanilla = Arc::clone(&book.recipes);
    book.accept(&packet, &tags);
    let found = ["raw_iron", "sand"].map(|name| book.recipes.smelted(item(name)).is_some());
    assert_eq!(found, expected);
    assert_eq!(book.recipes.all(), vanilla.all());
}

/// @agent claude-opus-5-6
#[test]
fn another_server_has_its_own_recipe_book() {
    let mut play = Play::new();
    let book = |play: &Play| play.simulation.component::<RecipeBook>();
    let vanilla = book(&play).recipes;
    let bread = shown(vec![bread(1, 1, DataComponentPatch::new())]);
    play.simulation
        .receive_packet(ClientboundGamePacket::RecipeBookAdd(bread));
    play.ticks(1);
    assert_eq!(book(&play).recipes.of(item("bread")).len(), 2);
    let login = make_basic_login_packet(DimensionKind::Overworld, "overworld".into());
    play.simulation.receive_packet(login);
    play.ticks(1);
    assert_eq!(book(&play).recipes.all(), vanilla.all());
}

/// @agent claude-opus-5-6
#[test]
fn a_custom_item_is_not_the_plain_one() {
    let tags = Blocks::default().tags;
    let mut book = RecipeBook::default();
    let vanilla = Arc::clone(&book.recipes);
    let template = ItemStackTemplate::from(ItemKind::Bread);
    let custom = template.with_component(MaxStackSize { count: 1 });
    book.show(&shown(vec![bread(1, 1, custom.component_patch)]), &tags);
    assert!(Arc::ptr_eq(&book.recipes, &vanilla));
}

/// @agent claude-opus-5-6
#[rstest]
#[case("mace", 1, 2)]
#[case("spyglass", 1, 3)]
#[case("waxed_chiseled_copper", 1, 2)]
#[case("iron_pickaxe", 3, 3)]
fn a_pattern_has_no_empty_sides(#[case] name: &str, #[case] width: usize, #[case] height: usize) {
    let recipes = RecipeBook::default().recipes;
    let mut sizes = recipes.of(item(name)).iter();
    let size = |recipe: &Recipe| (recipe.width, recipe.height()) == (width, height);
    assert!(sizes.any(size), "{:?}", recipes.of(item(name)));
}

type Items = BTreeMap<Item, u32>;

/// Plays what a plan says, in a land where only one wood grows.
///
/// @agent claude-opus-5-6
#[derive(Clone, Default)]
struct Trial {
    items: Items,
    chest: Items,
    offers: Vec<Offer>,
    wood: Item,
}

/// @agent claude-opus-5-6
fn items(items: &[(&str, u32)]) -> Items {
    let items = items.iter().map(|(name, count)| (item(name), *count));
    items.collect()
}

impl Trial {
    fn of(carried: &[(&str, u32)], wood: &str) -> Self {
        Self {
            items: items(carried),
            wood: item(wood),
            ..Self::default()
        }
    }

    fn next(&self, wanted: Item, count: u32) -> Result<Option<Step>, Obstacle> {
        static RECIPES: LazyLock<Arc<Recipes>> = LazyLock::new(|| RecipeBook::default().recipes);
        let mut inventory = Inventory::default();
        let slots = MAIN.zip(self.items.iter().filter(|(_, count)| **count > 0));
        for (slot, (item, count)) in slots {
            inventory.slots[slot] = item::ItemStack::new(*item, *count);
        }
        let speed = DestroySpeed::default();
        let drops_for = |resource: Resource, stack: &item::ItemStack| {
            let block = match resource {
                Resource::Stone => BlockKind::Stone,
                Resource::Coal => BlockKind::CoalOre,
                Resource::Iron => BlockKind::DeepslateIronOre,
                Resource::Gold => BlockKind::GoldOre,
                Resource::Diamond => BlockKind::DiamondOre,
                _ => BlockKind::Dirt,
            };
            let state = u32::from(block::BlockState::from(block)) as u16;
            let kind = ItemKind::from_u32(u32::from(stack.item.0)).expect("an item");
            speed.drops_for(&ItemStack::from(kind), state)
        };
        let mut sources = Sources::default();
        let stored = self.chest.iter().filter(|(_, count)| **count > 0);
        let stored = stored.map(|(item, count)| (*item, *count));
        sources.see_chest(BlockPos::ZERO, stored.collect());
        sources.see_offers(0, self.offers.clone());
        let stock = Stock {
            catalog: catalog(),
            registry: registry(),
            recipes: &RECIPES,
            drops_for: &drops_for,
            inventory: &inventory,
            sources: &sources,
            has_table: false,
            has_furnace: false,
            is_below: true,
        };
        stock.next_step(&[wanted], count)
    }

    fn remove(&mut self, kinds: &[Item], count: u32) {
        let mut left = count;
        for kind in kinds {
            let there = self.items.entry(*kind).or_default();
            let taken = left.min(*there);
            *there -= taken;
            left -= taken;
        }
        assert_eq!(left, 0, "{} is missing", catalog().name(kinds[0]));
    }

    fn has(&self, item: Item) -> bool {
        self.items.get(&item).is_some_and(|count| *count > 0)
    }

    fn burn(&mut self, ticks: u32) {
        let mut left = ticks;
        for (item, count) in &mut self.items {
            let burns = fuel_ticks(catalog(), &item::ItemStack::new(*item, 1));
            while left > 0 && burns > 0 && *count > 0 {
                *count -= 1;
                left = left.saturating_sub(burns);
            }
        }
        assert_eq!(left, 0, "the fire goes out");
    }

    fn take(&mut self, step: Step) {
        let (made, count) = match step {
            Step::Gather(Resource::Logs, count) => (self.wood, count),
            Step::Gather(resource, count) => (resource.drops(catalog(), registry())[0], count),
            Step::Hunt(_, item, count) => (item, count),
            Step::Grow(crop, count) => {
                let seed = crop.seed(catalog()).expect("an item");
                assert!(self.has(seed), "no seeds");
                (item(crop.names().2), count)
            }
            Step::Take(_, item, count) => {
                *self.chest.get_mut(&item).expect("it is there") -= count;
                (item, count)
            }
            Step::Trade { index, times, .. } => {
                let offer = self.offers[index].clone();
                for cost in &offer.costs {
                    self.remove(&[cost.item], cost.count * times);
                }
                (offer.result.item, offer.result.count * times)
            }
            Step::Craft(recipe, times) => {
                let has_table = self.has(item("crafting_table"));
                assert!(!recipe.needs_table() || has_table, "no table");
                for (kinds, count) in recipe.ingredients() {
                    self.remove(&kinds, count * times);
                }
                (recipe.result, recipe.count * times)
            }
            Step::Smelt(input, count) => {
                let recipes = RecipeBook::default().recipes;
                let smelting = recipes.smelted(input).expect("a recipe");
                assert!(self.has(item("furnace")), "no furnace");
                self.remove(&[input], count);
                self.burn(smelting.ticks * count);
                (smelting.result, smelting.count * count)
            }
        };
        *self.items.entry(made).or_default() += count;
    }

    fn obtain(&mut self, wanted: Item, count: u32) -> bool {
        let mut last: [Option<Step>; 2] = [None, None];
        for _ in 0..100 {
            let step = match self.next(wanted, count) {
                Ok(Some(step)) => step,
                end => return end.is_ok(),
            };
            let is_gathering = matches!(step, Step::Gather(..));
            if is_gathering && last.iter().all(|last| last.as_ref() == Some(&step)) {
                return false;
            }
            last = [Some(step.clone()), last[0].take()];
            self.take(step);
        }
        panic!("no end to {count} {}", catalog().name(wanted));
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&[("iron_ingot", 1), ("stone_pickaxe", 1), ("crafting_table", 1), ("coal", 8)])]
#[case(&[("iron_ingot", 27), ("redstone_block", 1), ("gold_nugget", 20)])]
#[case(&[("wheat", 9), ("coal", 9), ("iron_block", 1), ("diamond", 8)])]
#[case(&[("oak_log", 8), ("stick", 4), ("furnace", 1)])]
#[case(&[("cherry_log", 3), ("birch_planks", 4), ("oak_wood", 1)])]
#[case(&[("iron_pickaxe", 1), ("iron_sword", 1), ("golden_helmet", 1)])]
fn every_plan_ends(#[case] items: &[(&str, u32)]) {
    let recipes = RecipeBook::default().recipes;
    let mut wanted: Vec<Item> = recipes.all().iter().map(|recipe| recipe.result).collect();
    wanted.dedup();
    let counts = [1, 3].into_iter().cycle();
    for (wanted, count) in wanted.into_iter().step_by(37).zip(counts) {
        let from_nothing = Trial::of(&[], "oak_log").obtain(wanted, count);
        let carrying = Trial::of(items, "oak_log");
        let stored = Trial {
            chest: carrying.items.clone(),
            ..Trial::of(&[], "oak_log")
        };
        for mut trial in [carrying, stored] {
            let is_obtained = trial.obtain(wanted, count);
            assert!(is_obtained || !from_nothing, "{}", catalog().name(wanted));
        }
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case("shield", 1, &[], &[])]
#[case("chest", 2, &[], &[])]
#[case("white_bed", 3, &[], &[])]
#[case("barrel", 1, &[("cherry_log", 3)], &[])]
#[case("chiseled_bookshelf", 1, &[("birch_planks", 4), ("crafting_table", 1)], &[])]
#[case("iron_ingot", 1, &[], &[("stone_pickaxe", 1)])]
#[case("barrel", 1, &[], &[("crafting_table", 1)])]
#[case("potato", 33, &[("potato", 32)], &[])]
#[case("baked_potato", 4, &[], &[("potato", 2)])]
#[case("charcoal", 2, &[("furnace", 1), ("oak_wood", 1), ("birch_log", 3)], &[])]
#[case("white_stained_glass", 1, &[("bone_block", 1)], &[])]
fn what_can_be_made_is_made(
    #[case] wanted: &str,
    #[case] count: u32,
    #[case] carried: &[(&str, u32)],
    #[case] stored: &[(&str, u32)],
) {
    let stack = |name, count| item::ItemStack::new(item(name), count);
    let mut trial = Trial {
        chest: items(stored),
        offers: vec![Offer {
            costs: vec![stack("bone_block", 5)],
            result: stack("white_stained_glass", 1),
            left: 12,
        }],
        ..Trial::of(carried, "oak_log")
    };
    assert!(trial.obtain(item(wanted), count));
}

/// @agent claude-opus-5-6
#[rstest]
#[case("wooden_pickaxe", &[], "gather 6 logs")]
#[case("wooden_pickaxe", &[("birch_log", 6)], "craft 4 birch_planks")]
#[case("wooden_pickaxe", &[("birch_planks", 7)], "craft 1 crafting_table")]
#[case("wooden_pickaxe", &[("birch_planks", 7), ("stick", 2)], "craft 1 crafting_table")]
#[case("wooden_pickaxe", &[("oak_planks", 3), ("stick", 2), ("crafting_table", 1)], "craft 1 wooden_pickaxe")]
#[case("stone_pickaxe", &[("wooden_pickaxe", 1), ("stick", 2), ("crafting_table", 1)], "gather 16 stone")]
#[case("stone_pickaxe", &[("wooden_pickaxe", 1)], "gather 6 logs")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("cobblestone", 20), ("crafting_table", 1), ("stick", 4)], "craft 1 furnace")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4)], "gather 6 logs")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1)], "gather 3 iron")]
#[case("iron_pickaxe", &[("copper_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1)], "gather 3 iron")]
#[case("iron_pickaxe", &[("golden_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1)], "gather 16 stone")]
#[case("iron_pickaxe", &[("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1), ("raw_iron", 3)], "smelt 3 raw_iron")]
#[case("iron_pickaxe", &[("iron_nugget", 5), ("stone_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1)], "gather 3 iron")]
#[case("iron_pickaxe", &[("iron_block", 1), ("crafting_table", 1), ("stick", 4)], "craft 9 iron_ingot")]
#[case("bread", &[("wooden_hoe", 1), ("crafting_table", 1)], "gather 9 grass")]
#[case("bread", &[("wooden_hoe", 1), ("crafting_table", 1), ("wheat_seeds", 3)], "grow 3 wheat")]
#[case("bread", &[("hay_block", 1), ("crafting_table", 1)], "craft 9 wheat")]
#[case("white_bed", &[("oak_planks", 3), ("crafting_table", 1)], "hunt sheep for 3 white_wool")]
#[case("white_bed", &[("oak_planks", 3), ("crafting_table", 1), ("string", 12)], "craft 3 white_wool")]
#[case("charcoal", &[("oak_log", 1), ("coal", 1), ("furnace", 1)], "smelt 1 oak_log")]
#[case("cooked_beef", &[("furnace", 1), ("coal", 1)], "hunt cow for 1 beef")]
#[case("diamond_chestplate", &[("iron_pickaxe", 1), ("crafting_table", 1)], "gather 8 diamond")]
#[case("torch", &[("coal", 1)], "gather 6 logs")]
#[case("torch", &[("oak_log", 2), ("stick", 1), ("furnace", 1)], "smelt 1 oak_log")]
#[case("iron_pickaxe", &[("iron_ingot", 1), ("stone_pickaxe", 1), ("crafting_table", 1), ("furnace", 1), ("stick", 2), ("coal", 1)], "gather 3 iron")]
#[case("bucket", &[("iron_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("coal", 8)], "gather 3 iron")]
#[case("anvil", &[("iron_block", 3), ("crafting_table", 1), ("stone_pickaxe", 1), ("furnace", 1)], "gather 6 logs")]
#[case("iron_chain", &[("iron_ingot", 1), ("iron_pickaxe", 1), ("crafting_table", 1), ("furnace", 1), ("coal", 1)], "gather 3 iron")]
#[case("crafter", &[("iron_ingot", 5), ("redstone", 2), ("dropper", 1), ("crafting_table", 1)], "gather 6 logs")]
#[case("chest_minecart", &[("iron_pickaxe", 1), ("iron_ingot", 27)], "gather 6 logs")]
#[case("bread", &[("wooden_hoe", 1), ("crafting_table", 1), ("wheat_seeds", 1)], "gather 8 grass")]
#[case("tnt", &[("gunpowder", 5), ("crafting_table", 1)], "gather 4 sand")]
#[case("tnt", &[("crafting_table", 1)], "tnt is missing")]
#[case("golden_apple", &[], "golden_apple is missing")]
#[case("stick", &[("bamboo", 1)], "gather 6 logs")]
#[case("stick", &[("bamboo", 2)], "craft 1 stick")]
fn the_next_step(#[case] wanted: &str, #[case] items: &[(&str, u32)], #[case] step: &str) {
    let next = match Trial::of(items, "oak_log").next(item(wanted), 1) {
        Ok(Some(step)) => step.show(catalog()).to_string(),
        Ok(None) => "done".into(),
        Err(obstacle) => obstacle.to_string(),
    };
    assert_eq!(next, step);
}

/// @agent claude-opus-5-6
#[test]
fn nothing_stripped_is_felled() {
    let logs = Resource::Logs.drops(catalog(), registry());
    let names: Vec<&str> = logs.iter().map(|log| catalog().name(*log)).collect();
    assert!(names.contains(&"oak_log") && names.contains(&"crimson_stem"));
    let is_grown = |name: &&str| !name.contains("stripped") && !name.ends_with("_hyphae");
    assert!(names.iter().all(is_grown), "{names:?}");
}
