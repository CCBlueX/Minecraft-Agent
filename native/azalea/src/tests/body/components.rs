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

use crate::body::stacks::stack;
use crate::body::{Cooldowns, catalog};
use azalea::Identifier;
use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::protocol::packets::game::ClientboundCooldown;
use azalea::registry::builtin::{Attribute, ItemKind, MobEffect, Potion};
use azalea::registry::data::Enchantment;
use azalea::registry::item::components::{
    AttributeModifier, AttributeModifierDisplay, AttributeModifiers, AttributeModifiersEntry,
    BlocksAttacks, ChargedProjectiles, Damage, DataComponentTrait, Enchantments,
    EquipmentSlotGroup, Food, Glider, MobEffectDetails, MobEffectInstance, PotionContents,
    UseCooldown, Weapon,
};
use azalea::registry::item::template::ItemStackTemplate;
use azalea::registry::item::{ItemStack, components::patch::DataComponentPatch};
use minecraft_agent::item::{Charge, Components, EffectKind, EquipmentSlot};
use rstest::rstest;

/// @agent claude-opus-5-6
fn with(item: ItemKind, component: impl DataComponentTrait) -> Components {
    let stack = stack(&ItemStack::from(item).with_component(component));
    catalog().components(&stack).clone()
}

/// @agent claude-opus-5-6
fn vanilla(item: ItemKind) -> Components {
    let stack = stack(&ItemStack::from(item));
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
    assert_eq!((bread.nutrition, bread.can_always_eat), (11, true));
}

/// @agent claude-opus-5-6
#[test]
fn a_stack_can_lack_what_its_item_comes_with() {
    let shield = ItemStack::from(ItemKind::Shield).with_component::<BlocksAttacks>(None);
    let sword = ItemStack::from(ItemKind::IronSword).with_component::<AttributeModifiers>(None);
    let [shield, sword] = [shield, sword].map(|own| catalog().components(&stack(&own)).clone());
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
    let potion = stack(&ItemStack::from(ItemKind::Potion).with_component(contents));
    let shown = potion.effects.iter().flat_map(|all| all.iter());
    let shown: Vec<_> = shown
        .map(|effect| (effect.kind, effect.amplifier, effect.duration))
        .collect();
    assert_eq!(shown, effects);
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
fn only_what_the_chest_wears_glides() {
    let boots = ItemStack::from(ItemKind::IronBoots).with_component(Glider);
    let shirt = ItemStack::from(ItemKind::IronChestplate).with_component(Glider);
    let glides = [boots, shirt].map(|own| catalog().components(&stack(&own)).is_glider);
    assert_eq!(glides, [false, true]);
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
    let potion = stack(&ItemStack::from(ItemKind::SplashPotion).with_component(contents));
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
