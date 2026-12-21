package com.wisp.app.repo

import androidx.compose.runtime.Immutable

@Immutable
data class BuiltinEmote(
    val shortcode: String,
    val label: String,
    val url: String
)

/**
 * Single source of truth for Fire Wisp's built-in animated Pepe emotes,
 * Fire Wisp brand emotes, and default Unicode quick reactions.
 * Shortcodes are lowercase (matching firewisp-web/customEmotes.ts) while URLs
 * preserve exact live paths verified HTTP 200 image/webp on firewisp.de.
 */
object BuiltinEmotes {
    private const val BASE_URL = "https://firewisp.de/emotes"

    val DEFAULT_UNICODE_EMOJIS: List<String> = listOf(
        "\uD83E\uDDE1", "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83E\uDD19", "\uD83D\uDE80",
        "\uD83E\uDD17", "\uD83D\uDE02", "\uD83D\uDE22", "\uD83D\uDC68\u200D\uD83D\uDCBB",
        "\uD83D\uDC40", "\u2705", "\uD83E\uDD21", "\uD83D\uDC38", "\uD83D\uDC80",
        "\u26A1", "\uD83D\uDE4F", "\uD83C\uDF46"
    )

    val OLD_DEFAULT_UNICODE_EMOJIS: List<String> = listOf(
        "\u2764\uFE0F", "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83E\uDD19", "\uD83D\uDE80"
    )

    /** 7 verified live animated Pepe/peepo WebP emotes (HTTP 200 image/webp on firewisp.de). */
    val ANIMATED_PEPE_EMOTES: List<BuiltinEmote> = listOf(
        BuiltinEmote("pepelaugh", "Pepe Laugh", "$BASE_URL/standard/PepeLaugh.webp"),
        BuiltinEmote("pepehands", "Pepe Hands", "$BASE_URL/standard/PepeHands.webp"),
        BuiltinEmote("pepewhy", "Pepe Why", "$BASE_URL/standard/PepeWhy.webp"),
        BuiltinEmote("pepebruh", "Pepe Bruh", "$BASE_URL/standard/PepeBruh.webp"),
        BuiltinEmote("pepemoney", "Pepe Money", "$BASE_URL/standard/PepeMoney.webp"),
        BuiltinEmote("peepohey", "peepo Hey", "$BASE_URL/standard/peepoHey.webp"),
        BuiltinEmote("peepoclap", "peepo Clap", "$BASE_URL/standard/peepoClap.webp")
    )

    /** 35 verified live Fire Wisp & community custom emotes (HTTP 200). */
    val FIREWISP_EMOTES: List<BuiltinEmote> = listOf(
        // Reactions
        BuiltinEmote("fw_maxi", "Bitcoin shades", "$BASE_URL/webp/maxi.webp"),
        BuiltinEmote("fw_lol", "Laughing", "$BASE_URL/webp/lol.webp"),
        BuiltinEmote(
            "lol_scroop",
            "Scroop",
            "https://image.nostr.build/d0ba0b29cb43f80c934a08eb4720f66228179232838c8596278a9219f7bba1ff.png"
        ),
        BuiltinEmote("fw_moon", "To the moon", "$BASE_URL/webp/moon.webp"),
        BuiltinEmote("fw_like", "Thumbs up", "$BASE_URL/webp/like.webp"),
        BuiltinEmote("fw_purplebtc", "Purple Bitcoin heart", "$BASE_URL/webp/purplebtc.webp"),
        BuiltinEmote("fw_bolt", "Zap", "$BASE_URL/webp/bolt.webp"),
        BuiltinEmote("fw_thanks", "Thanks", "$BASE_URL/webp/thanks.webp"),
        BuiltinEmote("fw_clap", "Applause", "$BASE_URL/webp/clap.webp"),
        BuiltinEmote("fw_btchug", "Bitcoin hug", "$BASE_URL/webp/btchug.webp"),
        BuiltinEmote("fw_eyes", "Side eye", "$BASE_URL/webp/eyes.webp"),
        BuiltinEmote("fw_think", "Thinking", "$BASE_URL/webp/think.webp"),
        BuiltinEmote("fw_blown", "Mind blown", "$BASE_URL/webp/blown.webp"),
        BuiltinEmote("fw_shock", "Shocked", "$BASE_URL/webp/shock.webp"),
        BuiltinEmote("fw_sad", "Sad", "$BASE_URL/webp/sad.webp"),
        BuiltinEmote("fw_rage", "Angry", "$BASE_URL/webp/rage.webp"),
        BuiltinEmote("fw_hodl", "HODL", "$BASE_URL/webp/hodl.webp"),
        BuiltinEmote("fw_stack", "Stacking sats", "$BASE_URL/webp/stack.webp"),
        BuiltinEmote("fw_mine", "Bitcoin miner", "$BASE_URL/webp/mine.webp"),
        BuiltinEmote("fw_rekt", "REKT", "$BASE_URL/webp/rekt.webp"),
        BuiltinEmote("fw_21m", "21 million", "$BASE_URL/webp/21m.webp"),
        // Words
        BuiltinEmote("fw_gg", "GG", "$BASE_URL/webp/gg.webp"),
        BuiltinEmote("fw_omg", "OMG", "$BASE_URL/webp/omg.webp"),
        BuiltinEmote("fw_omfg", "OMFG", "$BASE_URL/webp/omfg.webp"),
        BuiltinEmote("fw_lfg", "LFG", "$BASE_URL/webp/lfg.webp"),
        BuiltinEmote("fw_wagmi", "WAGMI", "$BASE_URL/webp/wagmi.webp"),
        BuiltinEmote("fw_ngmi", "NGMI", "$BASE_URL/webp/ngmi.webp"),
        BuiltinEmote("fw_100", "100%", "$BASE_URL/webp/100.webp"),
        BuiltinEmote("fw_ohboy", "OH BOY", "$BASE_URL/webp/ohboy.webp"),
        BuiltinEmote("fw_gm", "GM", "$BASE_URL/webp/gm.webp"),
        // Originals
        BuiltinEmote("fw_cool", "Shades", "$BASE_URL/webp/cool.webp"),
        BuiltinEmote("fw_rocket", "Rocket", "$BASE_URL/webp/rocket.webp"),
        BuiltinEmote("fw_heart", "Purple heart", "$BASE_URL/webp/heart.webp"),
        BuiltinEmote("fw_bigredheart", "Big red heart", "$BASE_URL/webp/bigredheart.webp"),
        BuiltinEmote("fw_hug", "Love", "$BASE_URL/webp/hug.webp")
    )

    val ANIMATED_PEPE_MAP: Map<String, String> =
        ANIMATED_PEPE_EMOTES.associateTo(LinkedHashMap()) { it.shortcode to it.url }

    val FIREWISP_MAP: Map<String, String> =
        FIREWISP_EMOTES.associateTo(LinkedHashMap()) { it.shortcode to it.url }

    val ALL_BUILTIN_MAP: Map<String, String> = LinkedHashMap<String, String>().apply {
        putAll(ANIMATED_PEPE_MAP)
        putAll(FIREWISP_MAP)
    }

    /** Highlighted quick-access custom emotes surfaced at the top of reaction & live-chat pickers. */
    val QUICK_POPUP_EMOTES: List<BuiltinEmote> =
        ANIMATED_PEPE_EMOTES + FIREWISP_EMOTES.take(10)
}
