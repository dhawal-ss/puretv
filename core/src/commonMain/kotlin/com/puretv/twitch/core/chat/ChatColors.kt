package com.puretv.twitch.core.chat

/** One of the name colours any Twitch account may pick: Helix's [name] and the colour it draws as. */
data class NamedChatColor(val name: String, val hex: String) {
    /** "blue_violet" as "Blue violet". */
    val label: String get() = name.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** The text to send to chat to pick this colour. */
    val command: String get() = "/color $name"
}

/** The fifteen colours open to every account, in Twitch's own order, with the hex each draws as. */
val CHAT_COLOR_CHOICES: List<NamedChatColor> = listOf(
    NamedChatColor("blue", "#0000FF"),
    NamedChatColor("blue_violet", "#8A2BE2"),
    NamedChatColor("cadet_blue", "#5F9EA0"),
    NamedChatColor("chocolate", "#D2691E"),
    NamedChatColor("coral", "#FF7F50"),
    NamedChatColor("dodger_blue", "#1E90FF"),
    NamedChatColor("firebrick", "#B22222"),
    NamedChatColor("golden_rod", "#DAA520"),
    NamedChatColor("green", "#008000"),
    NamedChatColor("hot_pink", "#FF69B4"),
    NamedChatColor("orange_red", "#FF4500"),
    NamedChatColor("red", "#FF0000"),
    NamedChatColor("sea_green", "#2E8B57"),
    NamedChatColor("spring_green", "#00FF7F"),
    NamedChatColor("yellow_green", "#9ACD32"),
)

/** The named colour whose hex is [hex] (any case, with or without `#`), or null for a custom one. */
fun chatColorFor(hex: String?): NamedChatColor? {
    val key = hex?.trim()?.removePrefix("#")?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
    return CHAT_COLOR_CHOICES.firstOrNull { it.hex.removePrefix("#") == key }
}
