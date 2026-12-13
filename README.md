# StrataFront: WorldGen Overhaul

[![License: MPL-2.0](https://img.shields.io/badge/License-MPL_2.0-brightgreen.svg)](LICENSE)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.3-blue.svg)](#requirements)
[![Loader](https://img.shields.io/badge/Loader-Fabric-yellow.svg)](#requirements)

> 🌐 **Language:** **English** | [Русский](README.ru.md)

**StrataFront: WorldGen Overhaul** (`stratafront_wgo`) is a standalone Overworld world generator for **Minecraft Java 26.3 (Fabric)** combining geological relief, watershed hydrology, analytical tectonic cave systems, procedural forests with multi-scale wood, ambient ground clutter, and a live interactive **Atlas** editor.

---

## Highlights

- **Continental Geology & Mountain Relief** — Macro-continent islands with folded geological rock strata, hardness-aware erosion, strata-matched ore variants, craggy domain-warped ridges, glacial cirques, and **2–3 tectonic mountain rifts** per range.
- **Custom Geo-Biomes & Coastlines** — Eight datapack biomes (`Bryce Hoodoos`, `Desert Oasis`, `Sea Cliffs`, `Canadian Shield`, `Tsingy Spires`, `Volcanic Caldera`, `White Cliffs`, `Yosemite Valley`) alongside vanilla Overworld biomes, plus coastal sea arches, caves, and sea stacks.
- **Watershed Hydrology & Alpine Waterfalls** — Monotonic drainage networks with configurable river width (up to 1500 blocks) and length, headwater source lakes, smooth 8-level sloped rivers with adapted boat physics, underground cave rivers with karst columns, and self-contained **100–650 block** alpine lake-to-lake waterfalls.
- **Analytical Tectonic Caves** — Column-analytical `O(1)` underground geology featuring karst galleries, mountain rifts, high-altitude glacial caverns, breakdown chambers with underground lakes, vadose shafts, lava tubes, sea caves, deep mantle caverns, and multi-block speleothems.
- **Procedural Forests & Sized Wood** — 12 tree species × 30 procedural forms × 5 maturity tiers with terrain-hugging roots, sparse snow-only alpine spruces, sapling & village integration, fallen trunks with tapered multi-size stumps, and **`1.5×` / `1.25×` / `0.75×` / `0.5×`** wood blocks (logs, auto-connecting branches, slabs, stairs, vertical bark slabs) with custom selection/collision support.
- **Alpine Meadows, Camps & Ambient Clutter** — Grassy alpine pocket meadows on rocky mountains, Highland Pocket Camps with alpine ponds and vanilla biome tents, stepped rock-slab terraces, mossy boulders, mushrooms, pebbles, reeds, and granular sand drifts.
- **Live World Atlas Editor** — Configure ~200 terrain, climate, river, cave, ore, and biome parameters live on a pan/zoom map during world creation, search settings in English or Russian, choose from 8 built-in presets, or save/rename/duplicate/delete your own in `config/stratafront_wgo-presets.json` (with automatic `.bak` recovery).
- **Quality of Life & Performance** — Terrain-graded vanilla structures, grounded Ocean Monuments, and instant recipe-book unlocks on ingredient pickup (all 874 recipes).

---

## Requirements

- **Minecraft Java:** `26.3`
- **Java:** JDK `25` or newer
- **Fabric Loader:** `>= 0.19.5` (built with `0.20.1`)
- **Fabric API:** `0.168.0+26.3` or newer

---

## Installation & Usage

1. Place `stratafront_wgo-<version>.jar` (from `build/libs` or Releases) and **Fabric API** into the `mods/` folder of your Fabric `26.3` profile.
2. Open **Create New World → World**, set your seed, and select the **Stratafront** world type.
3. Create the world directly, or click **Customize** to open the **Atlas**:
   - Drag with the left mouse button to pan and scroll to zoom.
   - Click on any biome to inspect or tune its parameters.
   - Pick a built-in preset (`StrataFront`, `Chill`, `Small World`, `Extended 2K`, `Gigaphilia 4K`, `Extreme Hills`, `Infinite Plains`) or enter custom values and click **Apply**.
4. Save custom presets via **World Presets → My Presets → Save** (`config/stratafront_wgo-presets.json`). Saved presets and SF2 codes include world height. Older presets and SF1 codes keep your current height. Set the seed separately.

### Living World effects

When you select the **StrataFront** world type, **Living World effects** is already checked. New worlds use the full base StrataFront settings (1792 blocks high) with exactly seven options enabled: scenic detail, alpine shallows, edge crowns, waterfall strata, natural tree silhouettes, alder and larch, and their Canadian Shield biomes. This works without opening the Atlas, including new server worlds with `level-type=stratafront_wgo:overworld`. Vanilla worlds, Tree Studio and existing saves are unchanged.

The checkbox at the top of **World presets** stays as set when you pick a built-in or custom preset. Uncheck it to restore that preset’s original seven values and edit them individually. Other edits stay intact. The checkbox never changes height, seed, spawn settings or biome weights. For example, a zero Canadian Shield weight still prevents its woodlands.

New SF2 codes and A/B snapshots remember the checkbox and the original values. **Adopt B** copies B’s state while keeping your current height and seed. Older codes and entries, even those named “Living World”, have no checkbox metadata: all seven values belong to the base. Pasting an older code never adds effects on top of it.

---

## Building from Source

Point `JAVA_HOME` to **JDK 25** and run:

```bash
# Windows
.\gradlew.bat test build --no-daemon --max-workers=2

# Linux / macOS
./gradlew test build --no-daemon --max-workers=2
```

- Output JAR: `build/libs/stratafront_wgo-<version>.jar` (version is defined in `gradle.properties`).
- Isolated test client (4 GiB heap): `./gradlew runPackagedClient` (or `.\gradlew.bat runPackagedClient` on Windows).

---

## Rivers and regional climate

Low-gradient bends of major rivers can form floodplain meadows and oxbow lakes. Try newly generated chunks around X=3706, Z=28431 on seed `42` with the standard preset.

In the Atlas, open **Climate → Wind and rainfall**. The default `0` keeps the original climate. At `1`, westerlies bring moisture inland and ridges cast rain shadows. Pin the original view and change only this parameter to compare both maps at the same seed and height.

Use **Fjord frequency** to control the chance of surveying each island for a mountainous coastal outlet. Try `1` at scale 0.25 or higher with land fill set to zero. On seed `42`, look near X=364, Z=3451. The default is `0`.

## Compatibility

- **Incompatible with other global Overworld terrain/biome overhauls:** Tectonic, Terralith, JJThunder To The Max, Biomes O' Plenty, TerraBlender, TerraForged / ReTerraForged, William Wythers' Overhauled Overworld (WWOO), and similar Overworld generators.
- **Third-party optimization/visual mods:** Tested independently by pack/profile maintainers; verify combinations on a backup copy of your world.

---

## Documentation

- [Project Overview & Architecture (RU)](docs/PROJECT_OVERVIEW.md)
- [Geomorphology, Settings & Coordinates (RU)](docs/geomorphology-0.5.md)
- [Tectonic Caves, Waterfalls & World Bounds (RU)](docs/tectonic-0.6.md)
- [Updating Existing Worlds (RU)](docs/UPDATING.ru.md)
- [Bug Report Template (RU)](docs/BUG_REPORT.ru.md)

---

## Links

- **Homepage / Telegram:** https://t.me/tikiphonk
- **Source Code:** https://github.com/lenentwin/StrataFront
- **Issue Tracker:** https://github.com/lenentwin/StrataFront/issues

---

## License

Copyright (c) 2026 lenentwin

This project is licensed under the **Mozilla Public License 2.0 (MPL-2.0)** — see the [LICENSE](LICENSE) file for details.
