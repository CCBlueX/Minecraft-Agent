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

package net.ccbluex.agent.skills.market

/**
 * Normalizes Minecraft formatting codes, MiniMessage tags, Unicode small-caps / superscript letters and fullwidth
 * ASCII into plain ASCII text for reliable tooltip, menu and scoreboard parsing.
 *
 * @agent gemini-4-neon
 */
internal object TextNormalization {

    private val BUNGEE_HEX = Regex("§x(?:§[0-9a-fA-F]){6}", RegexOption.IGNORE_CASE)
    private val HEX_CODES = Regex("(?:[§&]#|<#)[0-9a-fA-F]{6}>?")
    private val LEGACY_CODES = Regex("§[0-9a-fk-orxA-FK-ORX]")
    private val MINI_MESSAGE_TAGS = Regex(
        "</?(?:gradient(?::[^>]*)?|color(?::[^>]*)?|bold|italic|underlined|strikethrough|obfuscated|reset|" +
            "black|dark_blue|dark_green|dark_aqua|dark_red|dark_purple|gold|gray|dark_gray|" +
            "blue|green|aqua|red|light_purple|yellow|white)>",
        RegexOption.IGNORE_CASE,
    )

    private val SMALL_CAPS: Map<Char, Char> = mapOf(
        'ᴀ' to 'a', 'ʙ' to 'b', 'ᴄ' to 'c', 'ᴅ' to 'd', 'ᴇ' to 'e', 'ꜰ' to 'f', 'ɢ' to 'g',
        'ʜ' to 'h', 'ɪ' to 'i', 'ᴊ' to 'j', 'ᴋ' to 'k', 'ʟ' to 'l', 'ᴍ' to 'm', 'ɴ' to 'n',
        'ᴏ' to 'o', 'ᴘ' to 'p', 'ǫ' to 'q', 'ꞯ' to 'q', 'ʀ' to 'r', 'ꜱ' to 's', 'ᴛ' to 't',
        'ᴜ' to 'u', 'ᴠ' to 'v', 'ᴡ' to 'w', 'ʏ' to 'y', 'ᴢ' to 'z',
        'ᵃ' to 'a', 'ᵇ' to 'b', 'ᶜ' to 'c', 'ᵈ' to 'd', 'ᵉ' to 'e', 'ᶠ' to 'f', 'ᵍ' to 'g',
        'ʰ' to 'h', 'ᶦ' to 'i', 'ⁱ' to 'i', 'ʲ' to 'j', 'ᵏ' to 'k', 'ˡ' to 'l', 'ᵐ' to 'm',
        'ⁿ' to 'n', 'ᵒ' to 'o', 'ᵖ' to 'p', 'ʳ' to 'r', 'ˢ' to 's', 'ᵗ' to 't', 'ᵘ' to 'u',
        'ᵛ' to 'v', 'ʷ' to 'w', 'ˣ' to 'x', 'ʸ' to 'y', 'ᶻ' to 'z',
    )

    fun stripAndNormalize(text: String): String {
        val stripped = text
            .replace(BUNGEE_HEX, "")
            .replace(HEX_CODES, "")
            .replace(MINI_MESSAGE_TAGS, "")
            .replace(LEGACY_CODES, "")
        var needsMap = false
        for (ch in stripped) {
            if (ch in SMALL_CAPS || ch in '\uFF01'..'\uFF5E') {
                needsMap = true
                break
            }
        }
        if (!needsMap) return stripped
        val out = StringBuilder(stripped.length)
        for (ch in stripped) {
            val mapped = SMALL_CAPS[ch]
                ?: if (ch in '\uFF01'..'\uFF5E') (ch.code - 0xFEE0).toChar() else ch
            out.append(mapped)
        }
        return out.toString()
    }
}
