# Stratafront 0.6 — тектонические пещеры

## Конфиг генерации

Сохрани пресет в Атласе. В профиле Minecraft открой `config/stratafront-presets.json` и добавь нужные секции внутрь `settings` выбранного пресета. Загрузить изменённый пресет можно при следующем открытии Атласа. Параметры, которых нет в JSON, получат значения по умолчанию. Старые параметры водопадов из `world_options` используются, пока секция `waterfalls` отсутствует.

```json
{
  "waterfalls": {
    "enabled": true,
    "chance": 0.83,
    "minimum_drop": 6,
    "maximum_drop": 78,
    "width": 9,
    "pool_depth": 1,
    "pool_radius": 13,
    "pressure": 1
  },
  "caves": {
    "enabled": true,
    "fault_spacing": 352,
    "fault_width": 8,
    "dip": 0.60,
    "hall_size": 24,
    "fault_end_taper": 40,
    "roof_cover": 11,
    "water_buffer": 5,
    "megacaverns": {
      "mode": "auto",
      "min_y_threshold": -128,
      "roof_cover": 48,
      "scale": 480,
      "height": 52,
      "pillar_chance": 0.38,
      "lava_sea_offset": 21
    },
    "entrances": {
      "enabled": true,
      "river_relief": 20,
      "mega_relief": 64,
      "mega_diameter": 50,
      "mega_chance": 0.13
    },
    "zones": {
      "enabled": true,
      "wet_threshold": 0.38,
      "dry_threshold": -0.25,
      "cold_threshold": -0.30,
      "alpine_relief": 125,
      "rich_depth_fraction": 0.52,
      "geothermal_threshold": 0.56,
      "weights": {"wet": 1, "dry": 1, "rich": 1, "glacial": 1, "geothermal": 1},
      "lichen_chance": 0.08,
      "puddle_chance": 0.14,
      "dry_ore_keep": 0.19,
      "rich_ore": 0.13,
      "thermal_ore": 0.10,
      "mega_gold": 0.095,
      "mega_diamond": 0.04
    }
  }
}
```

`fault_spacing` задаёт расстояние между основными разломами, `fault_width` влияет на их ширину, а `hall_size` — на расширение в местах пересечения. `fault_end_taper` задаёт высоту зоны, в которой разлом сужается над бедроком. `dip` задаёт горизонтальное смещение разлома на блок по вертикали.

Увеличение `water_buffer` утолщает породу под водоёмами. Для `megacaverns.mode` доступны `auto`, `on` и `off`. `lava_sea_offset` отсчитывается от нижней границы измерения. `caves.enabled` управляет тектоническими пустотами. Для подземных рек действует прежний `world_options.cave_river_chance`.

## Границы измерения

Настрой границы **до создания мира** с помощью датапака. Скопируй полный файл [overworld.json](../src/main/resources/data/stratafront/dimension_type/overworld.json) в датапак по пути `data/stratafront/dimension_type/overworld.json`. Измени `min_y`, `height` и `logical_height`. Верхняя граница вычисляется как `min_y + height` и исключается из мира. Обе границы должны быть кратны 16. Добавь датапак на экране создания мира и выбери тип мира Stratafront.

| Параметр | По умолчанию | Глубокий мир |
|---|---:|---:|
| `min_y` | −64 | −512 |
| `height` | 1792 | 2544 |
| `logical_height` | 1792 | 2544 |
| Последний Y | 1727 | 2031 |

> **Обновление для `1.0.x` (`MC 26.3`):** в актуальных версиях StrataFront упаковка Y в `BlockPos` расширена до 16 бит (`BlockPosHeightMixin`), поэтому встроены высотные ярусы до **`Abyss 4K`** (`-304..3791`, `4096` бл.) и **`Olympus 6K`** (`-256..5887`, `6144` бл.). Ограничение 12 бит (`0..4095` / `[-4096..4095]`) относится к внешним LOD-модам Distant Horizons `3.3.4` и Voxy SeedGen `0.3.1` — оба адаптера поддерживают высоты до `4096` бл. (`Abyss 4K`) и явно отклоняют `Olympus 6K`. Путь пресета по умолчанию: `data/stratafront_wgo/dimension_type/overworld.json`, пользовательские пресеты: `config/stratafront_wgo-presets.json`.
