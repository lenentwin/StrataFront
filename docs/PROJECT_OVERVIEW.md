# StrataFront — Полная архитектура и карта проекта

**Версия:** `1.2.0-26.3`
**Платформа:** Minecraft Java `26.3` · Fabric Loader `>=0.19.5` (сборка `0.20.1`) · Fabric API `0.168.0+26.3` · Java `25`

---

## 1. Генерация мира, высоты и геология (`terrain/` и `world/`)

### 1.1. Континенты, хребты, геология и высотные ярусы (`Island`, `ReliefGrid`, `TerrainEngine`, `ColumnBlocks`, `StrataHeightBypass`)
- Мир делится на макро-ячейки **`15 360 × 15 360`** блоков (`Island.SIZE`) с эллиптическими континентами, шельфом, фьордами (`fjord_frequency`), вулканами (`volcano_frequency`), низменностями и главным горным хребтом (`ridge_sections`, `ridge_gap_width`, `ridge_gap_depth`, `spur_strength`, `cliff_*`, `shelf_*`, `gorge_*`).
- **Складчатые породы (`FOLD`) и руды (`StrataOreBlocks`, `TuffOreStyle`):** пласты `STONE`, `ANDESITE`, `DIORITE`, `GRANITE`, `TUFF`, `COBBLESTONE`, `CALCITE`, а в аридных областях — `SANDSTONE` / `RED_SANDSTONE` / `TERRACOTTA`. Ванильные руды в породах StrataFront автоматически перемапливаются в соответствующие породные варианты (`remapVanillaOresToStrata`).
- **Высотные ярусы (`AtlasHeightTier`, `dimension_type/`):**
  - `Compact` (`-64..703`, `768` бл.), `Standard` (`-64..1727`, `1792` бл., по умолчанию), `Deep`, `Sky 2K`, `Extended 2K+`;
  - `Abyss 4K` (`overworld_abyss`, `-304..+3791`, `4096` бл.) и `Olympus 6K` (`overworld_olympus`, `-256..+5887`, `6144` бл.) с обходом потолка `Y=2032` (`BlockPosHeightMixin`, lossless 32-bit section NBT).
- **Кэш и fast-path:** lock-free кэш колонок `256×256` (`65 536` слотов) в `TerrainEngine` с `WeakReference`-ссылкой на `lastCell` и полной очисткой при остановке сервера (`clearAllCaches()`), плюс прямой упаковщик секций (`tryDirectFillSection`, `uniformDeepslate`, `uniformWater`) в `StrataGenerator.buildTerrain`. Детерминизм `TERRAIN` подтверждён на `1`, `2` и `4` рабочих потоках.

### 1.2. Климат, биомы и «Живой мир» (`TerrainEngine`, `StrataBiomeSource`, `BiomeKind`, `NaturalTransitions`)
- Региональные поля температуры и влажности с орографическим переносом влаги (`orographic_moisture`), искажением границ (`boundary_warp`), охлаждением с высотой и континентальностью.
- **Биомы:** базовые ванильные + 8 фирменных геобиомов (`white_cliffs`, `sea_cliffs`, `shield`, `desert_oasis`, `bryce_hoodoos`, `yosemite_valley`, `tsingy_spires`, `volcanic_caldera`) + лесные оверлеи Щита (`alder_carr`, `larch_woodland`) + 9 нативных региональных биомов (`steppe`, `prairie`, `mediterranean_scrubland`, `tallgrass_savanna`, `tundra`, `coral_atoll`, `barrier_reef`, `abyssal_ocean`, `volcanic_ocean`, флаг `regional_biomes`) + вертикальные пещерные биомы (`dry_caves`, `wet_caves`).
- **Эффекты «Живого мира» и экспериментальные настройки (включены во всех 7 встроенных пресетах и в `overworld.json`):** скальные отроги (`scenic_detail`), горные отмели (`alpine_shallows`), пласты водопадов (`waterfall_strata`), кроны на опушках (`edge_crowns`), реалистичные силуэты деревьев (`tree_silhouettes`), ольха и лиственница (`woodland_mix`, `woodland_biomes`), местные валуны (`local_boulders`), вертикальные пещерные биомы (`vertical_biomes`), орографическая влага (`orographic_moisture`), фьорды (`fjord_frequency`), `dry_hollows`, `jungle_soil`, `jungle_ferns`, `natural_meadows`, а также микрорельефы `Microgeomorphology`. В базовом пресете `StrataFront` горы усилены (`MOUNTAINS=2160`, `RIDGE_LENGTH=7400`, ярус `STANDARD -64..1727`). Для старых миров без ключей `TerrainSettings.defaults()` сохраняет значения `0`.

### 1.3. Реки, водопады, озёра, Microgeomorphology и геологические пещеры (`Drainage`, `RiverNetwork`, `LakeBasins`, `Microgeomorphology`, `MicrogeomorphologyDecorator`, `TectonicCaveGenerator`, `CaveEntrances`, `CaveZones`, `CaveDecorator`)
- Водосбор (`hydro_grid_spacing = 128`) строит монотонные русла с извилистостью, асимметрией берегов, поймами, террасами, каскадами и водопадами (`WaterfallSettings`), а при толстой кровле уводит русло под землю с локальной каменной оболочкой (`cave_river_protection`).
- **Природные микрорельефы (`Microgeomorphology` + `MicrogeomorphologyDecorator`):** детерминированная, независимая от порядка чанков система на базе полей рельефа/гидрологии/климата/геологии (9 параметров Атласа в `Tab.DETAILS`):
  - **Родники (`SpringSite`):** `2–7` бл. истоки, вытекающие 4-связные ручейки (впадают в реки/озёра или формируют мелкие пруды с прибрежными ивами `TreeShapes.willow` у крупных прудов), редкие мшистые валуны и галька, 100% герметичные берега.
  - **Эрозионные канавки (`GullySite`):** `1–4` бл. шириной и `1–3` бл. глубиной по уклону, с плавным выклиниванием, обнажением пород и ветвлением/слиянием.
  - **Высохшие ручьи (`DryStreamSite`):** `2–6` бл. извилистые сухие русла с геологическим дном, редкими герметичными остаточными лужицами и усиленными вади в аридных регионах.
- **Пещерные системы:** карстовые галереи, горные разломы, высокогорные ледяные соборы, обвальные купольные залы с водными/лавовыми озёрами, вадозные колодцы, конечные тектонические разломы, лавовые трубки, морские гроты и мантийные пещеры. Наружные горные входы в `CaveEntrances` прорежены, чтобы горные склоны оставались монолитными (~1 вход/км²).
- **Физика воды:** `LiquidBlockMixin` + `FlowingFluidMixin` помечают сгенерированную речную воду флагом `GENERATED` (течёт и набирается в ведро, не создаёт бесконечные источники).

---

## 2. Интеграция ванильных структур в рельеф (`StructureTerrainIntegration`, `StructurePlacementRules`, `ForestDecorator`)

Начиная с `0.17.0-dev.9` кастомные поселения, аванпосты и ориентиры отложены и сохранены в отдельной архивной ветке **`archive/settlements-017`** (тег `v0.17.0-dev.8`) под возможный отдельный аддон-мод. В основном моде StrataFront используется чистая **ванильная генерация структур** с сохранением всех улучшений посадки в рельеф:

- **`StructurePlacementRules` + `StrataGenerator.createStructures`:** проверка уклона/рельефа для ванильных поверхностных структур (деревни, аванпосты, храмы, руины) и посадка океанических монументов на дно (`groundOceanMonument`).
- **`StructureTerrainIntegration`:** адаптивные земляные террасы (`BEARD_THIN` / `BEARD_BOX`) с родным грунтом биома, мягкий срез верхних откосов склона и обратная засыпка подземных структур (`BURY` / `ENCAPSULATE`).
- **Защита фасадов от крон (`ForestDecorator`, `N061`):** отступ стволов `7` бл. и ветвей/листвы `2` бл. от контуров ванильных структур (`structureBoxes`) без прореживания леса вокруг.
- **Совместимость сохранений:** существующие миры `0.16.0-beta.59` и `0.17.0-dev.5–dev.8` (включая старые поля `meadow_mills` / `settlement_layouts` / `village_frequency` в `level.dat` и пресетах) открываются без ошибок.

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
  - Сводка профиля в подсказке пресетов (`AtlasEditorTools.summarize`, `N081`) и потабный сброс к значениям по умолчанию (`AtlasEditorTools.resetTab`, `N083`).
- **Полевой Атлас (`FieldAtlas`, клавиша `M`):**
  - Начиная с `0.17.0-dev.10` временно отключён в клиенте (`StratafrontClient`, убран `FieldPathChangeMixin` из `stratafront.mixins.json`) по решению владельца; исходники маршрутизатора сохранены неактивными.
  - **Стартовый экран, иконка и панорама (`StrataWelcomeScreen`, `TitleScreenMixin`, `assets/stratafront_wgo/icon.png`):** иконка мода 1:1 (`546×546` PNG), кастомная 360°-панорама (`panorama_0..5.png`) и экран со списком рекомендуемых и несовместимых модов без иконок со ссылками на Modrinth и CurseForge.
- **Сборка и тестирование:**
  - Требуется JDK 25 (`JAVA_HOME`);
  - Автоматический цикл: `.\NEON_TEST.ps1` (точечные классы) и `.\NEON_TEST.ps1 -Release` (`test --rerun build`, **99 наборов, 530 JUnit-тестов** в `1.2.0-26.3`, `maxParallelForks` до `12` с флагом `-PstrataTestForks=<N>` / `--forks <N>`, изоляция XML и проверка JAR);
  - `sources.jar` включает `LICENSE`, `build.gradle` и `gradle/**`; устаревший бинарный архив `src/main.rar` удалён из репозитория.
  - Серверный и клиентский QA: `qa/final-qa/` (`server-gate.init.gradle`, `client-gate.init.gradle`, `visual-kit/`).

---

## 5. Изменения линейки `1.1.0` → `1.2.0`

- **9 нативных региональных биомов (`RegionalBiomes`, `BiomeKind`, `StrataBiomeSource`, `gradle/custom-biomes-resources.gradle`):** 5 наземных (`steppe`, `prairie`, `mediterranean_scrubland`, `tallgrass_savanna`, `tundra`) и 4 морских (`coral_atoll`, `barrier_reef`, `abyssal_ocean`, `volcanic_ocean`) с визуальными атрибутами 26.3, тегами `minecraft:`/`c:` (включая все 11 недостающих ванильных тегов 26.3 и `c:is_snowy`; мелководный `barrier_reef` исключён из `ocean_monument`). Опция `WorldOption.REGIONAL_BIOMES` добавлена **в конец enum** (сохраняет ordinals и `settingsFingerprint` старых миров), выключена в `TerrainSettings.defaults()` и включена во всех пресетах `AtlasPreset` и `overworld.json`.
- **Исключение двойного тинта (`RegionalAtmosphere`):** все 9 нативных региональных биомов пропускаются при наполнении `climates`, что убирает повторное тонирование на всех 7 слоях (`SKY`, `AIR_FOG`, `WATER_FOG`, `GRASS`, `LEAVES`, `DRY_LEAVES`, `WATER`) для ванили, Sodium/Iris и удалённых SMP-клиентов без изменения сетевого протокола; `RegionalAtmospherePayloads` не отправляет лишние пакеты `SteppeChunkTintPayload`.
- **Насыщенность океанов (`MarineBenthic`, `MarineDecorator`):** развязан отбор бентоса от лимита кораллов (`benthicPickLimit`), увеличены лимиты на чанк (`benthicCap` 44/28 вместо 16, кораллы `14`/`9`, крупные `6`/`3`), добавлен `isBorderSafeBenthic`, два цикла `16×16` слиты в один, вырезаны ванильные `seagrass_*`/`kelp_*` в `volcanic_ocean`/`abyssal_ocean` (плюс трим в `MarineDecorator` для `VOLCANIC_OCEAN`) и `warm_ocean_vegetation`/`sea_pickle` в `coral_atoll`, а `CORAL_ATOLL`/`BARRIER_REEF` уважают `PLANT_DEPTH_LIMIT = 42`.
- **Региональная флора, спавн и Атлас (`RegionalGroundCover`, `AmbientClutterDecorator`, `MicrogeomorphologyDecorator`, `RiverBankHabitat`, `ExplorationSpawnRanker`, `AtlasRaster`):** переработаны 14 наземных регионов, добавлены `CORNFLOWER`/`POPPY`, пустынная сухая трава ограничена истинными аридными биомами, убрана генерация неподдерживаемого `PALE_MOSS` на `SNOW_BLOCK`, `ExplorationSpawnRanker` учитывает все 9 новых биомов без фантомных `MASK_EDGE`, а `AtlasRaster` строит `surfaceBiomes` при `REGIONAL_BIOMES=1` даже без `WOODLAND_BIOMES`.

## 6. Изменения линейки `1.0.0` → `1.1.0`

- **Вулканические кальдеры (критический фикс `1.1.0`):** общий расчёт `heightCeiling()` / `applyHeightCap()` в `Island.java`, учет `baseElev` и потолка при размещении вулкана, проверка `volcanoRimMarginClear()` и жёсткий кламп `fluidY <= minRimCapped - 6.0` — полностью устраняет торчащие вверх вертикальные цилиндры лавы/воды при сжатии вершины к лимиту высоты (`GIGAPHILIA`, высокий `vertical_scale`, низкие `maxY`).
- **Берега и устья рек (`1.1.0`):** непрерывный 2-фазный евклидов поиск кромки воды в `RiverBankHabitat` до `8.6` бл. (без порога `0.62` и ступеней `{1,2,4,7}`), 4-поясный переход с микро-детализацией, наклонённая доменно-искривлённая слоистость обрывов, мягкий мезо/микро-warp береговой линии (`Drainage`), изогнутые песчаные косы (`RiverMorphology`) и органическая каплевидная форма дельтовых островов (`RiverDelta`) при сохранении `river_rework = 0` бит-в-бит.
- **Voxy SeedGen прокси-деревья/структуры и новые формы крон (`1.1.0`):** общий потокобезопасный `StrataLodSurfaceDecorator` (для DH `3.3.4` и Voxy SeedGen `0.3.1` под `-Dstratafront.voxy.proxyFeatures=true`), исправлен баг закрытия общего провайдера при отмене `stride > 16`, переработаны силуэты `spruce`/`pine`/`larch`/`oak`/`dark_oak`/`pale_oak`/`birch`/`poplar`/`willow`/`jungle`/`cherry`/`acacia`/`mangrove` на `step=1/2/4` без раздувания ствола на `step=2`, исправлен недостижимый `slope <= 1.0` для альпийской ели.
- **Безопасная мультиплеерная атмосфера (`1.1.0`):** S2C-синхронизация `RegionalAtmospherePayloads` (`AtmosphereConfigPayload` + сжатые `4×4` байтовые сетки `SteppeChunkTintPayload` только для ненулевых степных чанков через `PlayerChunkSenderMixin`) без передачи мирового сида, динамическое подключение на выделенных серверах и Open-to-LAN, согласованный оттенок листвы степи (`BiomeColors.FOLIAGE_COLOR_RESOLVER` на ванильном рендере).
- **Улучшения Atlas UX (`N082`, `N084`, `N087`, `N088`):** янтарная отметка изменённых параметров относительно `TerrainSettings.defaults()` и динамический тултип базы, многошаговый стек отката/повтора `AtlasHistory` (64 шага, слияние `EDIT`, `Ctrl+Z`/`Ctrl+Y`/`Ctrl+Shift+Z`, пересчёт `invalid`), честные единицы измерения (`blk`/`blk²`/`Y`/`×`/`0..1`, без ложных `%`) и модальный предпросмотр diff перед применением импорта `SF1`/`SF2`.
- **Высокие и глубокие руды (`N049`):** устранено перекрытие битов RNG в `ColumnBlocks.highOre`/`deepOre`, закрыто окно железа `Y=385..419` в Abyss 4K, добавлены сбалансированные редкие жилы золота/редстоуна/лазурита/изумруда/алмаза в глубоких ядрах высоких гор, восстановлена глубокая полоса `minY+8..-65` в Extended/Abyss/Olympus, добавлен межсекционный Y-поиск в `remapVanillaOresToStrata` и учёт высоты `y` для `Blocks.TUFF` в `StrataOreBlocks`.
- **Continental Diversity (`IslandProfiles`):** 15 профилей суши (`Pangaea` по умолчанию для `StrataFront`, подобранные профили для остальных 6 встроенных пресетов; `TerrainSettings.defaults()` оставляет старые дефолты `0` для RC1).
- **Regional Identity (`RegionalHabitat`, `RegionalAtmosphere*`):** 15 экологических подрегионов без новых registry biome ID, lock-free кэш связности `AtomicLongArray(16384)`, 10 растений с лут-таблицами MC 26.3, пожелтение степной травы/дёрна (`Biome.getGrassColor`), singleplayer fallback атмосферы (уступает Iris/Photon), окраска подрегионов в 2D `BIOMES` и 3D `RELIEF_3D` слоях Атласа.
- **Oceanic Overhaul (`MarineRegions`, `OceanAtolls`, `OceanStructureGeology`):** 10 морских регионов, 6 форм кораллов, защита `Stronghold`, `Trial Chambers` и отбраковка затопленных шахт.
- **River Morphology & Dendritic Routing (`Drainage.floodDendritic`, `RiverReach.projectBank`, `RiverBankHabitat`):** изотропный дендритный сток (устраняет 45° «расчёску»), 9 стилей рек, 9 зональных 3-зонных архетипов берегов, 1-Lipschitz SDF-проекция берегов (в т. ч. на верхних частях дельтовых сегментов, 10 итераций golden-section) и удаление сломанного `RiverShoreTopology`.
- **Hydrology Overhaul 2.0 (`algorithm_version = 3`, `HydrologyGraph`, `LakeBasins`, `Drainage`, `MiniSubRiver`, `RiverReach`, `RiverProfile`, `RiverOxbow`, `RiverChute`, `RiverDelta`, `RiverLakeContact`, `RiverMorphology`, `RiverBankHabitat`, `ColumnBlocks`, `WaterfallSettings`):** исправлены дефекты P0 (терракотовые палитры берегов MC 26.3, waterlogged-декор только на source-воде, согласованные пороги водопадов/чаш/`SPILLING_WATER`/`FALLING_WATER`, непрерывные маски `RiverMorphology`, плавные контакты рек и озёр, пространственный индекс `chuteBuckets` и проверка `surface` в `MiniSubRiver`). Добавлены единый ациклический граф `HydrologyGraph`, иерархия озёр с водным балансом, гидравлическое масштабирование `W ~ Q^0.5` / `D ~ Q^0.4` (ручная ширина до `1500` бл.), сохранение прибрежных рек, типизированные `MiniSubRiver` (`TRIBUTARY`, `DISTRIBUTARY`, `MINI_CHANNEL`) без сухих тупиков, непрерывная синусоидальная огибающая меандров (`10–14W`), `cutOnly`-террасы `RiverChute`, внешние берега `RiverOxbow` и уникальные шельфовые дельты `RiverDelta`. Ветки `v0`/`v1` (по `pre.5`) и `v2` сохранены побитово.
- **LOD-совместимость (`compat/dh/`, `compat/voxy/`):** Distant Horizons `3.3.4` (`SURFACE_ONLY` с прокси-деревьями/структурами, `SURFACE_THEN_CHUNKS`, `CHUNKS_ONLY`) и Voxy `0.2.20-beta` + Voxy SeedGen `0.3.1` до `4096` блоков (`Abyss 4K`); `Olympus 6K` штатно отклоняется из-за 12-битного лимита самих LOD-модов. Ограничение `StrataSurfaceProvider.sampleCell`: на `stepBlocks >= 4` угловая передискретизация включается только у побережья (`|topSolidY - seaLevel| <= 8`) и на крутых сухих хребтах (`slope >= 0.42`), из-за чего узкие внутренние реки могут алиаситься в дальнем LOD.
- **Асинхронные команды (`StrataLocateCommand`):** `/strata info` (модельные регионы), `/strata locate region <id>` (до `60 000` бл.) и `/strata locate river_style <id>`.
