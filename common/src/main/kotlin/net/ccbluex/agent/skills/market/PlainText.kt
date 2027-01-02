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
 * What a player reads in a text: without colors, and with small caps and wide letters as plain ones.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal object PlainText {
    private val CODES = Regex("§x(?:§[0-9a-f]){6}|(?:[§&]#|<#)[0-9a-f]{6}>?|§[0-9a-fk-orx]", RegexOption.IGNORE_CASE)
    private val TAGS = Regex(
        "</?(?:(?:gradient|color)(?::[^>]*)?|bold|italic|underlined|strikethrough|obfuscated|reset|" +
            "(?:dark_)?(?:blue|green|aqua|red|purple|gray)|black|gold|light_purple|yellow|white)>",
        RegexOption.IGNORE_CASE,
    )
    private const val STYLED = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫꞯʀꜱᴛᴜᴠᴡʏᴢᵃᵇᶜᵈᵉᶠᵍʰᶦⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ"
    private const val PLAIN = "abcdefghijklmnopqqrstuvwyzabcdefghiijklmnoprstuvwxyz"

    fun of(text: String): String = text.replace(CODES, "").replace(TAGS, "").map {
        val styled = STYLED.indexOf(it)
        when {
            styled >= 0 -> PLAIN[styled]
            it in '\uFF01'..'\uFF5E' -> it - 0xFEE0
            else -> it
        }
    }.joinToString("")
}
