package com.wisp.app.ui.screen

import androidx.compose.runtime.Immutable

@Immutable
data class NappletGame(
    val id: String,
    val title: String,
    val description: String,
    val iconUrl: String,
    val naddr: String,
    val externalUrl: String? = null,
    val badgeLabel: String = "NAPPLET",
    val protocolLabel: String = "NIP-5D"
) {
    val playerUrl: String
        get() = externalUrl ?: "https://napplets.firewisp.de/play/?naddr=$naddr"
}

object FireWispNappletCatalog {
    val games: List<NappletGame> = listOf(
        NappletGame(
            id = "super-dogtoshi-kart",
            title = "Super Dogtoshi Kart",
            description = "Offline 60 Hz retro kart racer — Lugano Circuit (Day & Moonlit Night), Dogtoshi vs Catoshi, Mini 2x Class & Block Fort 21 Battle Arena.",
            iconUrl = "https://napplets.firewisp.de/media/super-dogtoshi-kart.png",
            naddr = "naddr1qqwxv6tjv4mkjums94eh2ur9wgkkgmm8w3hhx6rf944kzun5qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qyt8wumn8ghj7un9d3shjtnswf5k6ctv9ehx2aqzyq2q3wksfxat3gutjas8ttl7gy7r2gdmammze3xwx42jn86fw8ev5qcyqqqgjwg76zf2q"
        ),
        NappletGame(
            id = "wormstr",
            title = "Wormstr (Offline)",
            description = "2.5D turn-based bug artillery by negr0 (MIT) — pass-and-play (2-4 teams), AI, 8 Solo Campaigns & map editor 100% offline. Open in browser for online Nostr multiplayer.",
            iconUrl = "https://blossom.firewisp.de/059ec7ac3423f666b65df3e6b8558fbfee716720337728d19228c75a0ac34b8d.png",
            naddr = "naddr1qvzqqqyf8gpzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qy28wumn8ghj7un9d3shjtnyv9kh2uewd9hsz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsqp2enfwfjhw6tnwqkhwmmjd4ehgu3ddeshquq6urq38",
            externalUrl = "https://wormstr.vercel.app/",
            badgeLabel = "NAPP",
            protocolLabel = "kind:35130"
        ),
        NappletGame(
            id = "nostrblastmas",
            title = "NOSTRBLASTMAS",
            description = "Neo-arcade vertical shmup — 4 sectors (Frozen Relay Trench to Fiat Dreadnought Core), Swop Shop, bosses, vSats & supply drops.",
            iconUrl = "https://blossom.mypathtofire.de/7e2e3ceec3ccc9ff7ea6443b44c71dfd0e7727b4973aadb9843b2ab54faef808",
            naddr = "naddr1qqfxummnw3exymrpwd6x6ctn94hxzursqyt8wumn8ghj7un9d3shjtnswf5k6ctv9ehx2aqpz3mhxue69uhhyetvv9ujuerpd46hxtnfduq3wamnwvaz7tmjv4kxz7fwve5hyethd9ehqtnyv5pzq8y4pj06ayjqlweaskyjj6e8nltzepzx37nmc3acnad7ce7u6s6aqvzqqqyf8gmyju9l",
            externalUrl = "https://nostrblastmas.vercel.app/",
            badgeLabel = "NAPP",
            protocolLabel = "kind:35130"
        ),
        NappletGame(
            id = "operation-citadel",
            title = "Operation Citadel",
            description = "Sovereign 60Hz rail-shooter — Standard & Night Mode across 3 six-zone campaigns (Standard, Return Home, NWO Missions).",
            iconUrl = "https://blossom.mypathtofire.de/6ed1eef2c291403a47f2d60144ab45500dd2dae8a10542b9947da67dd2bea902",
            naddr = "naddr1qqtx7ur9wfshg6t0dckkx6t5v9jx2mpddeshquqpzemhxue69uhhyetvv9ujuurjd9kkzmpwdejhgqgcwaehxw309aex2mrp0yh8xmn0wf6zuum0vd5kzmqzyqwf2ryl46fyp7anmpvf994j087k9jzydra8h3rm386ma3nae4p46qcyqqqgjwsjm8r65",
            externalUrl = "https://operationcitadel.vercel.app/",
            badgeLabel = "NAPP",
            protocolLabel = "kind:35130"
        ),
        NappletGame(
            id = "nostr-snow-void",
            title = "Nostr Snow Void",
            description = "Retro pixel-art ski slalom time attack over Nostr — three runs (Void Run, Back To X, The Chase) in Quick & Full modes.",
            iconUrl = "https://blossom.mypathtofire.de/2a202801c1b2cc03f867690add2a8297813cd2397d010215287775e6ed7054fd",
            naddr = "naddr1qq2xummnw3ez6umwdamj6an0d9jz6mnpwpcqz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsq3samnwvaz7tmjv4kxz7fwwdhx7un59eek7cmfv9kqygquj5xflt5jgram8kzcj2tty70avtyyg68600z8hz04hmr8mn2rt5psgqqq3yaqta7c7c",
            externalUrl = "https://slalom-v2.vercel.app/",
            badgeLabel = "NAPP",
            protocolLabel = "kind:35130"
        ),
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
