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

use crate::blocks::Blocks;
use crate::body::hands::can_start_using;
use crate::body::stacks::Context;
use crate::body::{self, Cooldowns, can_glide_using, catalog, stacks};
use azalea::Identifier;
use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::entity::inventory::Inventory;
use azalea::inventory::{Menu, Player};
use azalea::protocol::packets::game::ClientboundCooldown;
use azalea::registry::Registry;
use azalea::registry::builtin::{Attribute, ItemKind, MobEffect, Potion};
use azalea::registry::data::Enchantment;
use azalea::registry::holder::Registries;
use azalea::registry::holder::default::{VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS, VANILLA_TAGS};
use azalea::registry::holder::tags::untyped::elements::UntypedTagElements;
use azalea::registry::holder::tags::{TagContents, Tags};
use azalea::registry::item::components::{
    self, AttributeModifier, AttributeModifierDisplay, AttributeModifiers, AttributeModifiersEntry,
    BlocksAttacks, ChargedProjectiles, Consumable, CookingFuel, Damage, DataComponentTrait,
    Enchantments, EquipmentSlotGroup, Food, Glider, MobEffectDetails, MobEffectInstance,
    PotionContents, ResolvableFloat, ResolvableInt, UseCooldown, Weapon,
};
use azalea::registry::item::template::ItemStackTemplate;
use azalea::registry::item::{ItemComponentsExt, ItemStack, components::patch::DataComponentPatch};
use azalea::registry::tags::items;
use minecraft_agent::item::{self, Charge, Components, EffectKind, EquipmentSlot};
use rstest::rstest;
use std::mem;
use std::sync::Arc;

/// @agent claude-opus-5-6
fn shown(stack: &ItemStack) -> item::ItemStack {
    stacks::stack(stack, &Context::default())
}

/// @agent claude-opus-5-6
fn with(item: ItemKind, component: impl DataComponentTrait) -> Components {
    let stack = shown(&ItemStack::from(item).with_component(component));
    catalog().components(&stack).clone()
}

/// @agent claude-opus-5-6
fn vanilla(item: ItemKind) -> Components {
    let stack = shown(&ItemStack::from(item));
    assert_eq!(stack.components, None);
    catalog().components(&stack).clone()
}

/// @agent claude-opus-5-6
fn modifier(attribute: Attribute, amount: f64, slot: EquipmentSlotGroup) -> AttributeModifiers {
    let modifier = AttributeModifier {
        id: Identifier::new("test"),
        amount,
        operation: AttributeModifierOperation::AddValue,
    };
    AttributeModifiers {
        modifiers: vec![AttributeModifiersEntry {
            kind: attribute,
            modifier,
            slot,
            display: AttributeModifierDisplay::Default,
        }],
    }
}

/// @agent claude-opus-5-6
fn enchanted(item: ItemKind, enchantment: Enchantment, level: i32) -> Components {
    let levels = [(enchantment, level)].into_iter().collect();
    with(item, Enchantments { levels })
}

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::DiamondSword, 7.0, 1.6, 0)]
#[case(ItemKind::NetheriteSword, 8.0, 1.6, 0)]
#[case(ItemKind::IronAxe, 9.0, 0.9, 100)]
#[case(ItemKind::Mace, 6.0, 0.6, 0)]
#[case(ItemKind::Stick, 0.0, 4.0, 0)]
fn vanilla_weapons(
    #[case] item: ItemKind,
    #[case] damage: f32,
    #[case] speed: f32,
    #[case] disables: u32,
) {
    let weapon = vanilla(item);
    assert_eq!(
        (weapon.attack_damage, weapon.disable_blocking_ticks),
        (damage, disables)
    );
    assert!((weapon.attack_speed - speed).abs() < 1.0e-6);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::TurtleHelmet, EquipmentSlot::Head, 2.0, 0.0)]
#[case(ItemKind::GoldenChestplate, EquipmentSlot::Chest, 5.0, 0.0)]
#[case(ItemKind::NetheriteLeggings, EquipmentSlot::Legs, 6.0, 3.0)]
#[case(ItemKind::ChainmailBoots, EquipmentSlot::Feet, 1.0, 0.0)]
#[case(ItemKind::Elytra, EquipmentSlot::Chest, 0.0, 0.0)]
fn vanilla_armor(
    #[case] item: ItemKind,
    #[case] slot: EquipmentSlot,
    #[case] armor: f32,
    #[case] toughness: f32,
) {
    let worn = vanilla(item);
    assert_eq!((worn.slot, worn.armor), (Some(slot), armor));
    assert_eq!(worn.armor_toughness, toughness);
    assert_eq!(worn.is_glider, item == ItemKind::Elytra);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::Bread, 5, 32, false)]
#[case(ItemKind::DriedKelp, 1, 16, false)]
#[case(ItemKind::RottenFlesh, 4, 32, true)]
#[case(ItemKind::ChorusFruit, 4, 32, true)]
#[case(ItemKind::GoldenApple, 4, 32, false)]
#[case(ItemKind::Potion, 0, 32, false)]
fn vanilla_food(
    #[case] item: ItemKind,
    #[case] nutrition: u8,
    #[case] consume_ticks: u32,
    #[case] is_harmful: bool,
) {
    let food = vanilla(item);
    assert_eq!(
        (food.nutrition, food.consume_ticks, food.is_harmful),
        (nutrition, consume_ticks, is_harmful)
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case(400, ResolvableFloat::Constant(2.0), 800)]
#[case(400, ResolvableFloat::Constant(0.0), 400)]
#[case(
    400,
    ResolvableFloat::Reference(Identifier::new("cooking/speed_default")),
    400
)]
fn a_fuel_burns_as_its_stack_says(
    #[case] ticks: i32,
    #[case] speed_multiplier: ResolvableFloat,
    #[case] expected: u32,
) {
    let fuel = CookingFuel {
        burn_time: ResolvableInt::Constant(ticks),
        speed_multiplier,
    };
    assert_eq!(vanilla(ItemKind::Cobblestone).burn_ticks, 0);
    assert_eq!(with(ItemKind::Cobblestone, fuel).burn_ticks, expected);
}

/// @agent claude-opus-5-6
#[test]
fn vanilla_tools_of_war() {
    assert!(vanilla(ItemKind::Shield).blocks_attacks);
    assert!(vanilla(ItemKind::TotemOfUndying).protects_from_death);
    assert!(vanilla(ItemKind::Trident).can_throw);
    assert_eq!(vanilla(ItemKind::FireworkRocket).flight_duration, 1);
    let crossbow = vanilla(ItemKind::Crossbow);
    assert_eq!((crossbow.charge_ticks, crossbow.charge), (25, None));
    let spear = vanilla(ItemKind::IronSpear);
    assert!(spear.is_piercing);
    assert_eq!(vanilla(ItemKind::WoodenSpear).attack_damage, 1.0);
    assert_eq!(spear.minimum_attack_charge, 1.0);
}

/// @agent claude-opus-5-6
#[test]
fn a_stack_says_what_it_is_worth() {
    let damage = modifier(Attribute::AttackDamage, 11.0, EquipmentSlotGroup::Mainhand);
    assert_eq!(with(ItemKind::IronSword, damage).attack_damage, 12.0);
    let armor = modifier(Attribute::Armor, 9.0, EquipmentSlotGroup::Armor);
    assert_eq!(with(ItemKind::IronHelmet, armor).armor, 9.0);
    let elsewhere = modifier(Attribute::Armor, 9.0, EquipmentSlotGroup::Feet);
    assert_eq!(with(ItemKind::IronHelmet, elsewhere).armor, 0.0);
    let weapon = Weapon {
        item_damage_per_attack: 1,
        disable_blocking_for_seconds: 2.5,
    };
    let sword = with(ItemKind::IronSword, weapon);
    assert_eq!(sword.disable_blocking_ticks, 50);
    let food = Food {
        nutrition: 11,
        saturation: 1.0,
        can_always_eat: true,
    };
    let bread = with(ItemKind::Bread, food);
    assert_eq!(bread.nutrition, 11);
}

/// @agent claude-opus-5-6
#[test]
fn a_stack_can_lack_what_its_item_comes_with() {
    let shield = ItemStack::from(ItemKind::Shield).with_component::<BlocksAttacks>(None);
    let sword = ItemStack::from(ItemKind::IronSword).with_component::<AttributeModifiers>(None);
    let [shield, sword] = [shield, sword].map(|own| catalog().components(&shown(&own)).clone());
    assert!(!shield.blocks_attacks);
    assert_eq!((sword.attack_damage, sword.attack_speed), (0.0, 4.0));
}

/// @agent claude-opus-5-6
#[test]
fn modifiers_apply_in_the_order_of_the_game() {
    use AttributeModifierOperation::{AddMultipliedBase, AddMultipliedTotal, AddValue};
    let all = [
        (AddMultipliedTotal, 1.0),
        (AddMultipliedBase, 0.5),
        (AddValue, 3.0),
    ];
    let mut modifiers = modifier(Attribute::AttackDamage, 0.0, EquipmentSlotGroup::Mainhand);
    let entry = modifiers.modifiers[0].clone();
    modifiers.modifiers.extend(all.map(|(operation, amount)| {
        let mut entry = entry.clone();
        entry.modifier.operation = operation;
        entry.modifier.amount = amount;
        entry
    }));
    assert_eq!(with(ItemKind::Stick, modifiers).attack_damage, 12.0);
    let endless = modifier(Attribute::AttackDamage, 1.0e9, EquipmentSlotGroup::Mainhand);
    assert_eq!(with(ItemKind::Stick, endless).attack_damage, 2048.0);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(Potion::StrongTurtleMaster, &[(EffectKind::Slowness, 5, 400), (EffectKind::Resistance, 3, 400)])]
#[case(Potion::LongRegeneration, &[(EffectKind::Regeneration, 0, 1800)])]
#[case(Potion::NightVision, &[])]
fn a_potion_shows_what_it_was_brewed_to(
    #[case] potion: Potion,
    #[case] effects: &[(EffectKind, u8, u32)],
) {
    let contents = PotionContents {
        potion: Some(potion),
        custom_color: None,
        custom_effects: Vec::new(),
        custom_name: None,
    };
    let potion = shown(&ItemStack::from(ItemKind::Potion).with_component(contents));
    let shown = potion.effects.iter().flat_map(|all| all.iter());
    let shown: Vec<_> = shown
        .map(|effect| (effect.kind, effect.amplifier, effect.duration))
        .collect();
    assert_eq!(shown, effects);
}

/// @agent claude-opus-5-6
#[test]
fn a_server_has_its_own_enchantments() {
    let mut registries = Registries {
        contents: VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS.clone(),
        ..Registries::default()
    };
    let known = &mut registries.contents.enchantment.map;
    let mut swap = |one: Enchantment, other: Enchantment| {
        let [one, other] = [one, other].map(|kind| known.get_index_of(&kind.into_ident()));
        let (one, other) = (one.expect("it is known"), other.expect("it is known"));
        let data = known[one].clone();
        known[one] = mem::replace(&mut known[other], data);
    };
    swap(Enchantment::Sharpness, Enchantment::Efficiency);
    swap(Enchantment::QuickCharge, Enchantment::Riptide);
    let enchantments = body::Enchantments::new(&registries);
    let context = Context::new(&enchantments, &Blocks::default(), None);
    let enchanted = |item: ItemKind, enchantment: Enchantment| {
        let levels = [(enchantment, 2)].into_iter().collect();
        ItemStack::from(item).with_component(Enchantments { levels })
    };
    let of = |item: ItemKind, enchantment: Enchantment| {
        let stack = stacks::stack(&enchanted(item, enchantment), &context);
        catalog().components(&stack).clone()
    };
    let axe = ItemKind::DiamondAxe;
    assert_eq!(of(axe, Enchantment::Sharpness).attack_damage, 9.0);
    assert_eq!(of(axe, Enchantment::Efficiency).attack_damage, 10.5);
    let sharp = enchanted(axe, Enchantment::Sharpness);
    assert_eq!(
        enchantments.attribute(&sharp, Attribute::MiningEfficiency),
        5.0
    );
    let crossbow = ItemKind::Crossbow;
    assert_eq!(of(crossbow, Enchantment::QuickCharge).charge_ticks, 25);
    assert_eq!(of(crossbow, Enchantment::Riptide).charge_ticks, 15);
    assert!(of(ItemKind::Trident, Enchantment::Riptide).can_throw);
    assert!(!of(ItemKind::Trident, Enchantment::QuickCharge).can_throw);
}

/// @agent claude-opus-5-6
#[test]
fn enchantments_change_what_a_stack_does() {
    let sword = enchanted(ItemKind::DiamondSword, Enchantment::Sharpness, 5);
    assert_eq!(sword.attack_damage, 10.0);
    let crossbow = enchanted(ItemKind::Crossbow, Enchantment::QuickCharge, 3);
    assert_eq!(crossbow.charge_ticks, 10);
    assert!(!enchanted(ItemKind::Trident, Enchantment::Riptide, 1).can_throw);
    assert!(enchanted(ItemKind::Trident, Enchantment::Loyalty, 1).can_throw);
}

/// @agent claude-opus-5-6
#[test]
fn a_worn_out_stack_stops_working() {
    assert!(!with(ItemKind::Elytra, Damage { amount: 431 }).is_glider);
    assert!(with(ItemKind::Elytra, Damage { amount: 430 }).is_glider);
    assert!(!with(ItemKind::Trident, Damage { amount: 249 }).can_throw);
}

/// @agent claude-opus-5-6
#[test]
fn a_glider_glides_in_its_own_slot() {
    let boots = ItemStack::from(ItemKind::IronBoots).with_component(Glider);
    let stick = ItemStack::from(ItemKind::Stick).with_component(Glider);
    let glides = [&boots, &stick].map(|own| catalog().components(&shown(own)).is_glider);
    assert_eq!(glides, [true, false]);
    let slots = [
        components::EquipmentSlot::Feet,
        components::EquipmentSlot::Chest,
    ];
    assert_eq!(
        slots.map(|slot| can_glide_using(&boots, slot)),
        [true, false]
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_shield_says_how_long_it_stays_down() {
    assert_eq!(vanilla(ItemKind::Shield).disable_cooldown_scale, 1.0);
    let tower = BlocksAttacks {
        disable_cooldown_scale: 0.0,
        ..ItemStack::from(ItemKind::Shield)
            .get_component::<BlocksAttacks>()
            .expect("it blocks")
            .clone()
    };
    let tower = with(ItemKind::Shield, tower);
    assert_eq!(
        (tower.blocks_attacks, tower.disable_cooldown_scale),
        (true, 0.0)
    );
}

/// @agent claude-opus-5-6
#[test]
fn what_heals_is_known_by_its_effects() {
    let healing = [
        ItemKind::GoldenApple,
        ItemKind::EnchantedGoldenApple,
        ItemKind::Bread,
    ];
    assert_eq!(
        healing.map(|food| vanilla(food).is_healing),
        [true, true, false]
    );
    let apple = ItemStack::from(ItemKind::GoldenApple);
    let apple: &Consumable = apple.get_component().expect("it is eaten");
    assert!(!with(ItemKind::Bread, apple.clone()).is_healing);
    let meal = Food {
        nutrition: 4,
        saturation: 1.0,
        can_always_eat: true,
    };
    let bread = ItemStack::from(ItemKind::Bread).with_component(apple.clone());
    let bread = shown(&bread.with_component(meal));
    assert!(catalog().components(&bread).is_healing);
    assert!(with(ItemKind::Stick, apple.clone()).is_healing);
}

/// @agent claude-opus-5-6
#[test]
fn a_server_says_what_an_arrow_is_and_how_fast_a_hand_strikes() {
    assert!(vanilla(ItemKind::SpectralArrow).is_arrow && !vanilla(ItemKind::Stick).is_arrow);
    let mut tags = VANILLA_TAGS.clone();
    let arrows = UntypedTagElements::new::<ItemKind>(vec![ItemKind::Stick.into()]);
    let arrows = (items::ARROWS.erase_type().clone(), arrows.expect("an item"));
    tags.extend(TagContents::new(vec![(
        ItemKind::NAME,
        Tags::new(vec![arrows]),
    )]));
    let context = Context {
        tags: Arc::new(tags),
        attack_speed: 5.0,
        ..Context::default()
    };
    let of = |item: ItemKind| {
        let stack = stacks::stack(&ItemStack::from(item), &context);
        catalog().components(&stack).clone()
    };
    assert!(of(ItemKind::Stick).is_arrow);
    assert!((of(ItemKind::DiamondSword).attack_speed - 2.6).abs() < 1.0e-6);
    let hand = stacks::stack(&ItemStack::Empty, &context);
    assert!((catalog().components(&hand).attack_speed - 5.0).abs() < 1.0e-6);
    let quiver = Inventory {
        carried: ItemStack::Empty,
        inventory_menu: Box::new(Menu::Player(Player {
            offhand: ItemStack::from(ItemKind::Stick),
            ..Player::default()
        })),
        ..Inventory::default()
    };
    let bow = ItemStack::from(ItemKind::Bow);
    let can_draw = |tags| can_start_using(&bow, &quiver, tags, false, false);
    assert!(can_draw(&context.tags) && !can_draw(&VANILLA_TAGS));
}

/// @agent claude-opus-5-6
#[test]
fn an_instant_meal_is_never_held_in_use() {
    let bread = ItemStack::from(ItemKind::Bread);
    let usual: &Consumable = bread.get_component().expect("it is eaten");
    let instant = Consumable {
        consume_seconds: 0.0,
        ..usual.clone()
    };
    let instant = bread.clone().with_component(instant);
    let inventory = Inventory::default();
    let eats = |food| can_start_using(food, &inventory, &VANILLA_TAGS, true, false);
    assert_eq!([&bread, &instant].map(eats), [true, false]);
}

/// @agent claude-opus-5-6
#[test]
fn enchantments_count_by_what_they_do() {
    let mut registries = Registries {
        contents: VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS.clone(),
        ..Registries::default()
    };
    let known = &mut registries.contents.enchantment.map;
    let of = |kind: Enchantment| kind.into_ident();
    for (own, like) in [
        (Enchantment::Lure, Enchantment::Loyalty),
        (Enchantment::Smite, Enchantment::Density),
    ] {
        let data = known[&of(like)].clone();
        known.insert(of(own), data);
    }
    let sent = body::Enchantments::new(&registries);
    let context = Context::new(&sent, &Blocks::default(), None);
    let levels = |context: &Context, kind: Enchantment| {
        let levels = [(kind, 3)].into_iter().collect();
        let stack = ItemStack::from(ItemKind::Stick).with_component(Enchantments { levels });
        let known = stacks::stack(&stack, context).enchantments;
        known.map_or_else(Vec::new, |known| known.to_vec())
    };
    let vanilla = Context::default();
    assert_eq!(levels(&vanilla, Enchantment::Lure), []);
    assert_eq!(
        levels(&context, Enchantment::Lure),
        [(item::Enchantment::Loyalty, 3)]
    );
    assert_eq!(
        levels(&context, Enchantment::Smite),
        [(item::Enchantment::Density, 3)]
    );
    for (kind, expected) in [
        (Enchantment::Protection, item::Enchantment::Protection),
        (Enchantment::Breach, item::Enchantment::Breach),
        (Enchantment::WindBurst, item::Enchantment::WindBurst),
    ] {
        assert_eq!(levels(&vanilla, kind), [(expected, 3)]);
    }
    assert_eq!(levels(&vanilla, Enchantment::FireProtection), []);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::Arrow, Charge::Arrow)]
#[case(ItemKind::SpectralArrow, Charge::Arrow)]
#[case(ItemKind::FireworkRocket, Charge::Firework)]
fn a_loaded_crossbow_shows_its_charge(#[case] kind: ItemKind, #[case] charge: Charge) {
    let items = vec![ItemStackTemplate {
        kind,
        count: 1,
        component_patch: DataComponentPatch::new(),
    }];
    let crossbow = with(ItemKind::Crossbow, ChargedProjectiles { items });
    assert_eq!(crossbow.charge, Some(charge));
}

/// @agent claude-opus-5-6
#[test]
fn a_potion_has_effects_of_its_own() {
    let details = MobEffectDetails {
        amplifier: 3,
        duration: 200,
        ambient: false,
        show_particles: true,
        show_icon: true,
        hidden_effect: None,
    };
    let contents = PotionContents {
        potion: Some(Potion::Healing),
        custom_color: None,
        custom_effects: vec![MobEffectInstance {
            id: MobEffect::Speed,
            details,
        }],
        custom_name: None,
    };
    let potion = shown(&ItemStack::from(ItemKind::SplashPotion).with_component(contents));
    let effects = potion.effects.expect("it has effects");
    let effects: Vec<_> = effects
        .iter()
        .map(|effect| (effect.kind, effect.amplifier))
        .collect();
    assert_eq!(
        effects,
        [(EffectKind::InstantHealth, 0), (EffectKind::Speed, 3)]
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_cooldown_holds_for_its_group() {
    let mut cooldowns = Cooldowns::default();
    let cool = |cooldowns: &mut Cooldowns, group: &str| {
        cooldowns.start(&ClientboundCooldown {
            cooldown_group: group.into(),
            duration: 20,
        });
    };
    let pearl = ItemStack::from(ItemKind::EnderPearl);
    let grouped = pearl.clone().with_component(UseCooldown {
        seconds: 1.0,
        cooldown_group: Some("test:thrown".into()),
    });
    cool(&mut cooldowns, "ender_pearl");
    assert_eq!((cooldowns.of(&pearl), cooldowns.of(&grouped)), (20, 0));
    cool(&mut cooldowns, "test:thrown");
    assert_eq!(cooldowns.of(&grouped), 20);
    cool(&mut cooldowns, "ender_pearl");
    assert_eq!(cooldowns.of(&grouped), 20);
}
