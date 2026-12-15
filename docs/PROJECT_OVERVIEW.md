# StrataFront — Полная архитектура и карта проекта

**Версия:** `1.0.0-pre.1`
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
  - Полная сборка и JUnit 5: `.\gradlew.bat test build --no-daemon` (**77 наборов, 413 тестов** в `1.0.0-pre.1`: 390 тестов основного генератора + 23 аналитических и многопоточных теста `EB-S1`);
  - Живой серверный QA: `qa/neon-dev10/verify_dev10_live.py` (основной `overworld`) и `qa/eb-s1/verify_100_pre1_live.py` (`experimental_beta` + регрессия `overworld` + рендер 6-панельного атласа).

---

## 5. Научно-экспериментальный тип мира `EB-S1` (`stratafront_wgo:experimental_beta`) и архив исследований (`research/`)

Начиная с предрелиза **`1.0.0-pre.1`**, рядом с основным типом мира `StrataFront` (`stratafront_wgo:overworld`, который остался без изменений и обратно совместим со всеми сохранениями и 7 пресетами `AtlasPreset`) добавлен независимый научный тип мира **«StrataFront · Земля EB-S1 (Эксперимент)»** (`stratafront_wgo:experimental_beta`, генератор `stratafront_wgo:eb_terrain`, источник биомов `stratafront_wgo:eb_climate`), реализующий 46-файловую спецификацию `research/`:

- **Чистое вычислительное ядро без зависимостей от Minecraft (`dev.stratafront.eb.core`):**
  - `EbPhilox` — контр-базированный `Philox4x32-10` (Salmon et al. 2011) со знаковым 64-битным счётчиком `(ix, iz)` и контролем диапазонов `(stream, epoch, field, event)`;
  - `EbCoords` — шкалы (`16 м/блок`, гидроячейка `512 м`, климат `16 384 м`, макровладелец Вороного `S(kx, kz)` за 9 проб), X-прежде-Z билинейная интерполяция и канонизация `-0.0 → +0.0`;
  - `EbCanonicalRecord` — канонический бинарный формат `"EBS1"` и `SHA-256` (FIPS 180-4);
  - `EbProfile` — предполётная проверка устойчивости (`W ≤ 98 304 м`, `η_w ≤ 0,25`, CFL склонов, резервы halo, границы `Ymin+8 < S < Ymax-32`) и физический `rulesDigest` (не зависящий от режима проекции).
- **10 научных дисциплин (`dev.stratafront.eb.science`):**
  - `EbTectonics` (`T1`, кинематика плит, точная рациональная обрезка рёбер Вороного на `BigInteger`, изостазия Эри + охлаждение Парсонса–Склейтера);
  - `EbGeology` (`G1`, 8 палеоэпизодов Фергюсона–Чёрча и Босшера–Шлагера, 6 классов коренных пород, срез контактов с 16-ULP сходимостью);
  - `EbOceanography` (`O1`, ограниченный D4 BFS `OceanFine/OceanCoarse`, теплоёмкость перемешанного слоя, диагностика волнового наката `W`);
  - `EbGeomorphology` (`M1`, 4×250 лет выветривания Хеймсата и регуляризованного нелинейного переноса Роринга с halo 8 и точным по-классовым журналом масс);
  - `EbClimate` (`C1`, инсоляция FAO-56, аналитическое 12-месячное периодическое решение температуры, 2-шаговый обмен воздуха, пар Мерфи–Купа, 16-шаговая адвекция ±X, Hargreaves–Samani `ET0`);
  - `EbGlaciology` (`G1`, повторяющийся снежный год, 20-летний спин-ап, 4 шага SIA Глена `n=3` с чебышёвским halo);
  - `EbSoilsAndKarst` (`S1` + `K1`, кривые ван Генухтена / Карсела–Пэрриша, аналитический периодический водный баланс корней, резервуары `τ=90/5 дн.`, двухфазный одношаговый карстовый перенос, растворение кальцита Дрейбродта–Габровшека и пост-экологический `SOC`);
  - `EbHydrology` (`B0`, индексированный Priority-Flood `spill`, свёртка чаш, ранги плато BFS, событийный баланс озёр `basin(C, I)` с `SPLIT_POOL`, гидравлика Дадли + Маннинга, 1000-летняя эпоха `SPACE` и полный guard-откат топологии);
  - `EbP2Solver` (`P2`, отдельное исследовательское расширение K≤2 межобластных сухих портов `Класс 2 → 1 → 0 → Океан` для ограниченных ансамблей);
  - `EbEcology` (`E1` + `P-E1`, равновесие Тильмана по 5 ФГР и одностадийный дискретный точечный процесс Матерна II на окне `T = C ⊕ 18`).
- **Рантайм, проектор, клиент и команды (`dev.stratafront.eb.runtime`, `dev.stratafront.world.eb`, `EbPresetScreen`, `StrataLocateCommand`):**
  - `EbDomainSolver` + `EbOwnerCache` — ациклический DAG макровладельца, кэш `≤384 МиБ`, `≤2` параллельных scratch-конверта, single-flight без взаимоблокировок;
  - `EbProjector` — нелинейное вертикальное сжатие `§6.1` и два режима проекции (`STRICT_B0` и `CARTOGRAPHIC_B0` с явным `ProjectionLoss` при идентичном физическом `SHA-256`);
  - `EbPresetScreen` — экран настройки `EB-S1` с маркированным грубым предпросмотром (`Рельеф H0`, `Литология G1`, `Температура T2m`, `Осадки P`), переключателем проекции и высоты мира;
  - Команды `/strata eb info` (полная сводка 10 дисциплин в единицах СИ) и `/strata eb audit` (аудит водного/осадочного баланса и кэша макровладельца).
- **Научный архив (`StrataFront/research/`):** все 46 документов спецификации (`INDEX.md`, `ARCHITECTURE.md`, `CONTRACTS.md`, `CARBON-HANDOFF.md`, `VALIDATION.md`, `ATTRIBUTION.md` и 40 предметных глав в 10 каталогах) хранятся непосредственно в репозитории.
