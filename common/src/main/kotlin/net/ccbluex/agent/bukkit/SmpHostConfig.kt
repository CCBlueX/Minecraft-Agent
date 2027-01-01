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

package net.ccbluex.agent.bukkit

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.games.smp.AnvilOptions
import net.ccbluex.agent.skills.games.smp.BrewOptions
import net.ccbluex.agent.skills.games.smp.EnchantingOptions
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions
import net.ccbluex.agent.skills.games.smp.KitRenewalOptions
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SmithingOptions
import net.ccbluex.agent.skills.games.smp.StasisOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.VillagerOptions
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import java.util.Locale

/**
 * Fluent full-stack SMP attachment configuration for [SmpHost] on Paper 26.4.1 and Spigot 1.8.8: bundles restock,
 * combat-kit renewal, rolling fair-value sniping, autonomous brewing, villager hall trading, anvil enchanting,
 * Smithing Table Netherite upgrades, Enchanting Table bootstrapping, optional party override, initial stash and base
 * economy into one Java-callable value.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmpHostConfig @JvmOverloads constructor(
    public val restock: RestockOptions = RestockOptions(),
    public val kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
    public val fairValue: FairValueOptions = FairValueOptions(),
    public val brewing: BrewOptions = BrewOptions.DISABLED,
    public val villagerHall: VillagerOptions = VillagerOptions.DISABLED,
    public val anvilUpgrade: AnvilOptions = AnvilOptions.DISABLED,
    public val party: PartyOptions? = null,
    public val initialStash: StashState = StashState(),
    public val baseEconomy: Economy? = null,
    public val smithingUpgrade: SmithingOptions = SmithingOptions.DISABLED,
    public val enchantingLoop: EnchantingOptions = EnchantingOptions.DISABLED,
    public val grindstone: GrindstoneOptions = GrindstoneOptions.DISABLED,
    public val netheriteCrafting: NetheriteCraftOptions = NetheriteCraftOptions.DISABLED,
    public val stasisRescue: StasisOptions = StasisOptions.DISABLED,
) {
    /**
     * Returns a copy with [options] for consumable restocking.
     */
    public fun withRestock(options: RestockOptions): SmpHostConfig = copy(restock = options)

    /**
     * Returns a copy with [options] for combat-kit renewal and XP mending.
     */
    public fun withKitRenewal(options: KitRenewalOptions): SmpHostConfig = copy(kitRenewal = options)

    /**
     * Returns a copy with [options] for rolling fair-value sniping and exposure limits.
     */
    public fun withFairValue(options: FairValueOptions): SmpHostConfig = copy(fairValue = options)

    /**
     * Returns a copy with [options] for autonomous potion brewing and zero-cost supplies.
     */
    public fun withBrewing(options: BrewOptions): SmpHostConfig = copy(brewing = options)

    /**
     * Returns a copy with [options] for villager trading-hall loops.
     */
    public fun withVillagerHall(options: VillagerOptions): SmpHostConfig = copy(villagerHall = options)

    /**
     * Returns a copy with [options] for anvil enchanting and gear repair.
     */
    public fun withAnvilUpgrade(options: AnvilOptions): SmpHostConfig = copy(anvilUpgrade = options)

    /**
     * Returns a copy with [options] for Smithing Table diamond-to-Netherite upgrades.
     */
    public fun withSmithingUpgrade(options: SmithingOptions): SmpHostConfig = copy(smithingUpgrade = options)

    /**
     * Returns a copy with [options] for Enchanting Table lapis bootstrapping.
     */
    public fun withEnchantingLoop(options: EnchantingOptions): SmpHostConfig = copy(enchantingLoop = options)

    /**
     * Returns a copy with [options] for Grindstone trash-gear XP recycling.
     */
    public fun withGrindstone(options: GrindstoneOptions): SmpHostConfig = copy(grindstone = options)

    /**
     * Returns a copy with [options] for Netherite ingot crafting and template duplication.
     */
    public fun withNetheriteCrafting(options: NetheriteCraftOptions): SmpHostConfig = copy(netheriteCrafting = options)

    /**
     * Returns a copy with [options] for Ender-Pearl stasis-chamber rescues and SOS callouts.
     */
    public fun withStasisRescue(options: StasisOptions): SmpHostConfig = copy(stasisRescue = options)

    /**
     * Returns a copy with [options] overriding the profile's [PartyOptions].
     */
    public fun withParty(options: PartyOptions): SmpHostConfig = copy(party = options)

    /**
     * Returns a copy with [stash] as the initial vault state.
     */
    public fun withInitialStash(stash: StashState): SmpHostConfig = copy(initialStash = stash)

    /**
     * Returns a copy with [economy] backing [net.ccbluex.agent.skills.games.smp.LevelSenses].
     */
    public fun withBaseEconomy(economy: Economy?): SmpHostConfig = copy(baseEconomy = economy)

    public companion object {
        @JvmField
        public val DEFAULT: SmpHostConfig = SmpHostConfig()

        /**
         * Creates a default [SmpHostConfig] builder for fluent Kotlin or Java configuration.
         */
        @JvmStatic
        public fun builder(): SmpHostConfig = DEFAULT

        /**
         * Parses a case-insensitive SMP party [Role] name (`general`, `farmer`, `trader`, `watcher`), or null when
         * unrecognized.
         */
        @JvmStatic
        public fun parseRole(raw: String?): Role? =
            raw?.trim()?.uppercase(Locale.ROOT)?.let { name -> Role.entries.firstOrNull { it.name == name } }
    }
}
