package com.wisp.app.ui.screen

import androidx.compose.runtime.Immutable

@Immutable
data class NappletGame(
    val id: String,
    val title: String,
    val description: String,
    val iconUrl: String,
    val naddr: String
) {
    val playerUrl: String
        get() = "https://napplets.firewisp.de/play/?naddr=$naddr"
}

object FireWispNappletCatalog {
    val games: List<NappletGame> = listOf(
        NappletGame(
            id = "minefield",
            title = "Minefield",
            description = "Dark 9×9 minesweeper with 10 energy cores, safe first reveal, lightning markers, and personal best.",
            iconUrl = "https://napplets.firewisp.de/media/minefield.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqfxv6tjv4mkjums94kkjmn9ve5k2mry70qlaz"
        ),
        NappletGame(
            id = "relay-rush",
            title = "Relay Rush",
            description = "Neon Nostr arcade survival — collect zaps, dodge spam bots, and trigger relay shields.",
            iconUrl = "https://napplets.firewisp.de/media/relay-rush.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qy28wumn8ghj7un9d3shjtnyv9kh2uewd9hsz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsqpxenfwfjhw6tnwqkhyetvv9uj6un4wd5qx6j63w"
        ),
        NappletGame(
            id = "mempool-drifter",
            title = "Mempool Drifter",
            description = "Neon vector Asteroids-style shooter — blast splitting spam blobs, dodge drones, and collect zaps.",
            iconUrl = "https://napplets.firewisp.de/media/mempool-drifter.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qy28wumn8ghj7un9d3shjtnyv9kh2uewd9hsz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsqpsenfwfjhw6tnwqkk6etdwphk7mpdv3exjen5v4eq89ywjw"
        ),
        NappletGame(
            id = "zap-maze",
            title = "Zap Maze",
            description = "Clear the relay grid, collect Zap Shards, and evade four hunting spam programs.",
            iconUrl = "https://napplets.firewisp.de/media/zap-maze.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqgkv6tjv4mkjums94axzupdd4sh5egw2tpqx"
        ),
        NappletGame(
            id = "zap-runner",
            title = "Zap Runner",
            description = "Run the relay lanes at rising speed, collect Zap Shards and virtual sats, and dodge the noise.",
            iconUrl = "https://napplets.firewisp.de/media/zap-runner.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqfkv6tjv4mkjums94axzupdwf6kumn9wg2zudx0"
        ),
        NappletGame(
            id = "nostr-defense",
            title = "Nostr Defense",
            description = "Build relay towers beside the wire, funnel waves of spam packets, and keep the client synced.",
            iconUrl = "https://napplets.firewisp.de/media/nostr-defense.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqtxv6tjv4mkjums94hx7um5wgkkgetxv4h8xeg2xpd2z"
        ),
        NappletGame(
            id = "proof-of-puzzle",
            title = "Proof of Puzzle",
            description = "Rotate circuit tiles to connect the Firewisp source to every relay target on a daily seeded board.",
            iconUrl = "https://napplets.firewisp.de/media/proof-of-puzzle.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94c8ymm0vckk7e3dwp6h57nvv5t3asy4"
        ),
        NappletGame(
            id = "relay-architect",
            title = "Relay Architect",
            description = "Design relay topologies on a grid, link nodes, and keep the mesh alive through traffic stress.",
            iconUrl = "https://napplets.firewisp.de/media/relay-architect.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94ex2mrp0ykkzunrdp5hgetrwsxkdk38"
        ),
        NappletGame(
            id = "satoshi-miner",
            title = "Satoshi Miner",
            description = "Tap the miner, buy rigs and upgrades, and mine toward the 21,000,000 virtual sat cap.",
            iconUrl = "https://napplets.firewisp.de/media/satoshi-miner.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqtxv6tjv4mkjums94ekzar0wd5xjttdd9hx2uspvmksa"
        ),
        NappletGame(
            id = "lightning-racer",
            title = "Lightning Racer",
            description = "Steer the Lightning lanes, boost with charge, dodge spam barriers, and beat the pace car.",
            iconUrl = "https://napplets.firewisp.de/media/lightning-racer.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94kxjemgw3hxjmn894exzcm9wgkff028"
        ),
        NappletGame(
            id = "relay-defenders",
            title = "Relay Defenders",
            description = "Defend the Nostr network against waves of spam bots, scraper drones, and the Centralization Engine.",
            iconUrl = "https://napplets.firewisp.de/media/relay-defenders.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94ex2mrp0ykkgetxv4hxgetjwvnya4qz"
        )
    )
}
