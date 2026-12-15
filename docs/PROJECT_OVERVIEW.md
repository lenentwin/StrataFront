# StrataFront — Полная архитектура и карта проекта

**Версия:** `0.17.0-dev.8`
**Платформа:** Minecraft Java `26.3` · Fabric Loader `>=0.19.5` · Fabric API `0.168.0+26.3` · Java `25`

---

## 1. Генерация мира, высоты и геология (`terrain/` и `world/`)

### 1.1. Континенты, хребты, геология и высотные ярусы (`Island`, `ReliefGrid`, `TerrainEngine`, `ColumnBlocks`, `StrataHeightBypass`)
- Мир делится на макро-ячейки **`15 360 × 15 360`** блоков (`Island.SIZE`) с эллиптическими континентами, шельфом, фьордами (`fjord_frequency`), вулканами (`volcano_frequency`), низменностями и главным горным хребтом (`ridge_sections`, `ridge_gap_width`, `ridge_gap_depth`, `spur_strength`, `cliff_*`, `shelf_*`, `gorge_*`).
- **Складчатые породы (`FOLD`) и руды (`StrataOreBlocks`, `TuffOreStyle`):** пласты `STONE`, `ANDESITE`, `DIORITE`, `GRANITE`, `TUFF`, `COBBLESTONE`, `CALCITE`, а в аридных областях — `SANDSTONE` / `RED_SANDSTONE` / `TERRACOTTA`. Ванильные руды в породах StrataFront автоматически перемапливаются в соответствующие породные варианты (`remapVanillaOresToStrata`).
- **Высотные ярусы (`AtlasHeightTier`, `dimension_type/`):**
  - `Compact` (`-64..703`, `768` бл.), `Standard` (`-64..1727`, `1792` бл., по умолчанию), `Deep`, `Sky 2K`, `Extended 2K+`;
  - `Abyss 4K` (`overworld_abyss`, `-304..+3791`, `4096` бл.) и `Olympus 6K` (`overworld_olympus`, `-256..+5887`, `6144` бл.) с обходом потолка `Y=2032` (`BlockPosHeightMixin`, lossless 32-bit section NBT).
- **Кэш и fast-path:** lock-free кэш колонок `64×64` в `TerrainEngine` и прямой упаковщик секций (`tryDirectFillSection`, `uniformDeepslate`, `uniformWater`) в `StrataGenerator.buildTerrain`. Детерминизм `TERRAIN` подтверждён на `1`, `2` и `4` рабочих потоках.

### 1.2. Климат, биомы и «Живой мир» (`TerrainEngine`, `StrataBiomeSource`, `BiomeKind`, `NaturalTransitions`)
- Региональные поля температуры и влажности с орографическим переносом влаги (`orographic_moisture`), искажением границ (`boundary_warp`), охлаждением с высотой и континентальностью.
- **Биомы:** базовые ванильные + 8 фирменных геобиомов (`white_cliffs`, `sea_cliffs`, `shield`, `desert_oasis`, `bryce_hoodoos`, `yosemite_valley`, `tsingy_spires`, `volcanic_caldera`) + лесные оверлеи Щита (`alder_carr`, `larch_woodland`) + вертикальные пещерные биомы (`dry_caves`, `wet_caves`).
- **Эффекты «Живого мира» (`AtlasLivingEffects`, включены в базовом `overworld.json`):** скальные отроги (`scenic_detail`), горные отмели (`alpine_shallows`), пласты водопадов (`waterfall_strata`), кроны на опушках (`edge_crowns`), реалистичные силуэты деревьев (`tree_silhouettes`), ольха и лиственница (`woodland_mix`, `woodland_biomes`), местные валуны (`local_boulders`), а также отдельные опции `dry_hollows`, `jungle_soil`, `jungle_ferns`, `natural_meadows`.

### 1.3. Реки, водопады, озёра и геологические пещеры (`Drainage`, `RiverNetwork`, `LakeBasins`, `TectonicCaveGenerator`, `CaveEntrances`, `CaveZones`, `CaveDecorator`)
- Водосбор (`hydro_grid_spacing = 128`) строит монотонные русла с извилистостью, асимметрией берегов, поймами, террасами, каскадами и водопадами (`WaterfallSettings`), а при толстой кровле уводит русло под землю с локальной каменной оболочкой (`cave_river_protection`).
- **Пещерные системы:** карстовые галереи, горные разломы, высокогорные ледяные соборы, обвальные купольные залы с водными/лавовыми озёрами, вадозные колодцы, конечные тектонические разломы, лавовые трубки, морские гроты и мантийные пещеры.
- **Физика воды:** `LiquidBlockMixin` + `FlowingFluidMixin` помечают сгенерированную речную воду флагом `GENERATED` (течёт и набирается в ведро, не создаёт бесконечные источники).

---

## 2. Поселения, аванпосты и ориентиры `0.17.0` (`SettlementLayouts`, `CustomStructureLocator`, `StructureStudioGenerator`, `MeadowMill`, `HillHome`, `LandmarkPlacer`, `JungleSettlement`)

Все **16 из 16** структур каталога `0.17.0` **включены по умолчанию** в новых мирах StrataFront (`overworld.json`: `meadow_mills: true`, `stone_mills: true`, `settlement_layouts: true`; `village_frequency = 1.0`, `outpost_frequency = 1.0`, `landmark_frequency = 1.0`). Все ванильные деревни и аванпосты во всех биомах (включая `yosemite_valley` и кастомные геобиомы) заменяются кастомными схемами. Старые миры `0.16.0-beta.59` сохраняют обратную совместимость (`false` fallback в `StrataGenerator.CODEC`), а все постройки уважают `generate-structures=false`.

- **Нативный `/locate structure stratafront_wgo:...` (`CustomStructureLocator` + `StrataGenerator.findNearestMapStructure`):** зарегистрированы все 16 структур и 6 тегов (`#stratafront_wgo:village`, `#stratafront_wgo:village_type`, `#stratafront_wgo:outpost`, `#stratafront_wgo:mill`, `#stratafront_wgo:landmark`, `#stratafront_wgo:all`).
- **Тестовая витрина `StrataFront · Витрина построек` (`stratafront_wgo:structure_studio`, `StructureStudioGenerator`) + команда `/stratatest`:** плоский мир-галерея с автопостройкой всех 16 структур и мгновенным телепортом/спавном любой структуры (`/stratatest <имя>`, `/stratatest spawn <имя>`, `/stratatest gallery`).
- **Деревни (все дома переработаны с фахверком, крышами, дымоходами, ставнями, цветочными ящиками и уютными интерьерами):**
  - **№01 `market_green`** (`69×16×45`), **№02 `terrace_village`** (`27×17×25`, монолитная каменная подпорная стена с арками и крытым павильоном колокола), **№03 `desert_well`** (`30×14×43`, купольные террасы), **№04 `savanna_square`** (`50×15×29`, пагода и саманные виллы), **№05 `taiga_yard`** (`36×16×32`, северные шале), **№06 `snowy_lane`** (`31×16×32`, горные шале со снежными коньками), **№07 `jungle_crowns`** (`13×21×31`) и **№08 `jungle_tiers`** (`16×17×30`, строго в `minecraft:jungle`).
- **Аванпосты разбойников (полностью переработанные многоярусные крепости с бойницами, знамёнами, шатрами, клетками и мишенями):**
  - **№09 `plains_watch`** (`17×24×25`, 4-ярусная башня с машикулями, барбаканом и шпилем);
  - **№10 `slope_watch`** (`19×20×24`, склоновый бастион с казармой, рампой, сигнальной жаровней и 3-ярусной башней);
  - **№11 `arid_outpost`** (`23×19×20`, пустынная касба-крепость с зубчатыми стенами, клетками и 3-ярусной башней с куполом).
- **Отдельные ориентиры (`MeadowMill`, `HillHome`, `LandmarkSite`/`LandmarkPlacer`, сбалансированные сетки `CARAVANSERAI_GRID=20`, `FERRY_GRID=10`, `JungleSettlement.GRID=14`):**
  - **№12 `meadow_mill`** и **№13 `stone_mill`** на лугах;
  - **№14 `old_ferry`** (`8×7×8`, сухая пристань у открытой речной воды);
  - **№15 `caravanserai`** (`17×8×23`, засушливый караван-сарай);
  - **№16 `hill_home`** (`16×10×15`, землянка в склоне).

---

## 3. Лес, деревья, древесина и наземный декор (`trees/`, `clutter/`, `wetland/`)

- **11 лесных пород + ольха/лиственница + ива (`TreeShapes`, `ForestDecorator`):** 5 возрастов, 30 процедурных вариантов на комбинацию, детерминированная решётка без швов на границах чанков, рост из саженцев (`GrownTrees` + `TreeGrowerMixin`), питомник `/treestudio` (`TreeStudioGenerator`).
- **Защита фасадов от крон (`ForestDecorator`, `N061`):** отступ стволов `7` блоков и ветвей/листвы `2` блока от контуров структур сохраняет фасады и двери чистыми без прореживания окружающего леса.
- **Разноразмерная древесина (`SizedWoodParts`, `BranchLog`, `VerticalBarkSlab`):** размеры `0.5×`, `0.75×`, `1.25×`, `1.5×`, автостыковка веток, коллизии и рейкаст (`WoodPickingMixin`, `WoodBlockCollisionsMixin`, поддержка Lithium).
- **Наземный декор и болотная флора (`AmbientClutterDecorator`, `FieldShrubs`, `LakePlantDecorator`, `MeadowFlowers`):** валуны, песчаные наносы, кустарники, камыш, рогоз, лотосы, цветущие кувшинки.

---

## 4. Атлас редактора, Полевой Атлас, миксины и сборка (`client/`, `mixin/`)

- **Атлас редактора (`AtlasScreen`, `AtlasParameter`, `AtlasParameterSearch`, `AtlasEditorTools`, `AtlasCompare`, `AtlasPresetLibrary`):**
  - 12 вкладок, полный двуязычный поиск (RU/EN + алиасы и нормализация `ё → е`), A/B-сравнение вариантов мира, разрез недр (`AtlasSectionPanel`), переход по координатам `[G]`, история отмены/повтора пресетов;
  - Раздельные частоты `village_frequency`, `outpost_frequency`, `landmark_frequency` (`N079`), сводка профиля в подсказке пресетов (`AtlasEditorTools.summarize`, `N081`), потабный сброс к значениям по умолчанию (`AtlasEditorTools.resetTab`, `N083`).
- **Полевой Атлас (`FieldAtlasScreen`, `FieldBlocks`, `FieldPath`, `FieldRouteProfile`):**
  - Режимы прогноза и «Блоки» (только загруженные чанки рядом с игроком), поиск сухого пешего пути `A → [C] → B`, профиль высот с набором/спуском/максимальным уклоном (`N095`) и разбиением разрывов без выдуманных мостов (`N097`), а также подсветка наблюдаемых ориентиров (`колокол`, `сундук`, `кровать`, `фонарь`) строго из текущего загруженного кадра (`N092`).
  - **Стартовый экран и панорама (`StrataWelcomeScreen`, `TitleScreenMixin`):** восстановлена кастомная 360°-панорама главного меню (`panorama_0..5.png`) и экран со списком рекомендуемых (Оптимизация и LOD / Полное погружение) и несовместимых модов без иконок со ссылками на Modrinth и CurseForge.
- **Сборка и тестирование:**
  - Требуется JDK 25 (`JAVA_HOME`);
  - Полная сборка и JUnit 5: `.\gradlew.bat --offline --no-daemon --max-workers=2 test build` (**73 набора, 406 тестов** в `0.17.0-dev.8`);
  - Живой серверный QA: `qa/neon-dev7/run_all_regressions.py` и `qa/neon-dev8/verify_dev8_live.py`.
