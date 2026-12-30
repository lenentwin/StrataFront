package dev.stratafront.trees;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.RegionalClimate;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.HighlandTerraceDecorator;
import dev.stratafront.world.RiverBridgeDecorator;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Deterministic wind-broken &amp; windthrown tree structure decorator (v4+) with full custom NBT support.
 *
 * <p>Replaces procedural bent alpine krummholz with grounded, storm-snapped trunks, splintered snags,
 * and uprooted windthrow structures aligned with {@link RegionalClimate#windDirX/Z} (never pointing
 * straight uphill into steep cliff walls). Supports live user-built {@code .nbt} structures exported
 * directly from Tree Studio ({@code config/stratafront_wgo/structures/windbroken/*.nbt}) as well as
 * bundled mod resources ({@code /data/stratafront_wgo/structure/windbroken/index.txt}) and 5 clean
 * built-in starter blueprints.</p>
 */
public final class WindBrokenTreeDecorator {
    public static final int GRID = 64;
    public static final int REACH = 16;
    private static final long MAX_NBT_BYTES = 4L * 1024L * 1024L;
    private static final int MAX_TEMPLATE_BLOCKS = 8192;
    private static final int MAX_TEMPLATE_EXTENT = 24;
    private static final int MAX_TEMPLATE_MIN_DY = -8;
    private static final int MAX_TEMPLATE_MAX_DY = 48;
    public static final String CATEGORY_WINDBROKEN = "windbroken";
    public static final List<String> STUDIO_STYLES_RU = List.of(
        "Слом пня", "Слом со стволом", "Выворотень", "Горный слом", "Бурелом"
    );

    private static final int CELL_CACHE_SIZE = 2048;
    private static final int CELL_CACHE_MASK = CELL_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedCell> CELL_CACHE = new AtomicReferenceArray<>(CELL_CACHE_SIZE);
    private static final ConcurrentHashMap<RemapKey, BlockState> REMAP_CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger LIBRARY_VERSION = new AtomicInteger(1);
    private static volatile Library LIBRARY;

    private static final String[] WOOD_TOKENS = {
        "dark_oak", "pale_oak", "oak", "birch", "spruce", "jungle", "acacia", "mangrove", "cherry", "poplar"
    };

    private static final Rotation[] ROTATIONS = {
        Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90
    };
    // Unit vectors for where local +X (downwind) points after each MC Rotation
    private static final int[] ROT_DIR_X = {1, 0, -1, 0};
    private static final int[] ROT_DIR_Z = {0, 1, 0, -1};

    public record BlockEntry(int dx, int dy, int dz, BlockState state) {}

    public record Template(
        String id,
        TreeShapes.Wood speciesFilter,
        boolean exactBlocks,
        boolean fromCustomNbt,
        BlockEntry[] blocks,
        int minDx,
        int maxDx,
        int minDz,
        int maxDz,
        int minDy,
        int maxDy
    ) {}

    public record ExportResult(Path file, int blockCount, int sizeX, int sizeY, int sizeZ) {}

    private record Library(int version, int searchReach, List<Template> custom, List<Template> bundled, List<Template> builtin) {}

    private record RemapKey(BlockState source, TreeShapes.Wood target) {}

    private record PlacementSpec(
        int anchorX,
        int anchorY,
        int anchorZ,
        Rotation rotation,
        TreeShapes.Wood localWood,
        Template template,
        int minX,
        int maxX,
        int minZ,
        int maxZ
    ) {}

    private record CachedCell(
        WeakReference<TerrainEngine> terrainRef,
        long seed,
        int gx,
        int gz,
        int libraryVersion,
        PlacementSpec spec
    ) {}

    @FunctionalInterface
    public interface VoxelSink {
        void accept(int x, int y, int z, BlockState state, boolean leaves);
    }

    private WindBrokenTreeDecorator() {}

    /** Root directory for user-exported structures ({@code <configDir>/stratafront_wgo/structures}). */
    public static Path structuresRoot() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(Stratafront.ID).resolve("structures");
        } catch (Throwable ignored) {
            return Path.of("config", Stratafront.ID, "structures");
        }
    }

    public static Path categoryDir(String category) {
        String safe = sanitizeName(category);
        if (safe.isEmpty()) {
            safe = CATEGORY_WINDBROKEN;
        }
        return structuresRoot().resolve(safe);
    }

    public static String sanitizeName(String raw) {
        if (raw == null) {
            return "";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".nbt")) {
            lower = lower.substring(0, lower.length() - 4);
        }
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length() && sb.length() < 64; i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                sb.append(c);
            }
        }
        String clean = sb.toString();
        return clean.equals(".") || clean.equals("..") ? "" : clean;
    }

    /** Clears cell/remap caches during memory pressure trims or world exit. */
    public static void clearCaches() {
        for (int i = 0; i < CELL_CACHE_SIZE; i++) {
            CELL_CACHE.set(i, null);
        }
        REMAP_CACHE.clear();
    }

    /**
     * Hot-reloads user-built {@code .nbt} structures from {@code config/stratafront_wgo/structures/windbroken/}
     * and bundled resources without restarting Minecraft.
     *
     * @return number of loaded custom {@code .nbt} templates
     */
    public static int reloadCustomStructures() {
        synchronized (WindBrokenTreeDecorator.class) {
            int nextVer = LIBRARY_VERSION.incrementAndGet();
            Library fresh = loadLibrary(nextVer);
            LIBRARY = fresh;
            clearCaches();
            return fresh.custom().size();
        }
    }

    public static int customTemplateCount() {
        return library().custom().size();
    }

    public static List<String> listExportedNames(String category) {
        Path dir = categoryDir(category);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                .map(p -> p.getFileName().toString())
                .filter(n -> n.toLowerCase(Locale.ROOT).endsWith(".nbt"))
                .map(n -> n.substring(0, n.length() - 4))
                .sorted()
                .forEach(out::add);
        } catch (IOException ignored) {
        }
        return out;
    }

    /**
     * Suppresses standing trees &amp; shrubs directly inside a deterministic v4+ wind-broken tree footprint
     * so live trunks never clip through fallen windthrows or custom user structures.
     */
    public static boolean blocksTreeAt(TerrainEngine terrain, long seed, int x, int z) {
        if (terrain == null || !terrain.settings().isV4OrLater()) {
            return false;
        }
        if (terrain.settings().landscape().forestDensity() <= 0.0) {
            return false;
        }
        int reach = library().searchReach();
        int gx0 = Math.floorDiv(x - reach, GRID);
        int gx1 = Math.floorDiv(x + reach, GRID);
        int gz0 = Math.floorDiv(z - reach, GRID);
        int gz1 = Math.floorDiv(z + reach, GRID);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                PlacementSpec spec = cachedPlacementInCell(terrain, seed, gx, gz);
                if (spec == null) {
                    continue;
                }
                if (x >= spec.minX() - 1 && x <= spec.maxX() + 1
                    && z >= spec.minZ() - 1 && z <= spec.maxZ() + 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Places deterministic v4+ wind-broken tree structures intersecting this chunk. */
    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        if (terrain == null || !terrain.settings().isV4OrLater()) {
            return;
        }
        if (terrain.settings().landscape().forestDensity() <= 0.0) {
            return;
        }
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int x1 = x0 + 15;
        int z1 = z0 + 15;
        int reach = library().searchReach();
        int gx0 = Math.floorDiv(x0 - reach, GRID);
        int gx1 = Math.floorDiv(x1 + reach, GRID);
        int gz0 = Math.floorDiv(z0 - reach, GRID);
        int gz1 = Math.floorDiv(z1 + reach, GRID);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                PlacementSpec spec = cachedPlacementInCell(terrain, seed, gx, gz);
                if (spec == null) {
                    continue;
                }
                if (spec.maxX() < x0 || spec.minX() > x1 || spec.maxZ() < z0 || spec.minZ() > z1) {
                    continue;
                }
                if (overlapsStructure(spec, structureBoxes)) {
                    continue;
                }
                renderIntoChunk(chunk, terrain, spec, x0, z0, x1, z1, pos);
            }
        }
    }

    /** Chunk-free exact 3D voxel sampler for SGVK near-LOD (stride=1) parity. */
    public static void sampleExactTile(
        TerrainEngine terrain, long seed, int minX, int minZ, int maxX, int maxZ, VoxelSink sink
    ) {
        if (terrain == null || sink == null || !terrain.settings().isV4OrLater()) {
            return;
        }
        if (terrain.settings().landscape().forestDensity() <= 0.0) {
            return;
        }
        int reach = library().searchReach();
        int gx0 = Math.floorDiv(minX - reach, GRID);
        int gx1 = Math.floorDiv(maxX + reach, GRID);
        int gz0 = Math.floorDiv(minZ - reach, GRID);
        int gz1 = Math.floorDiv(maxZ + reach, GRID);
        int minY = terrain.bounds().minY();
        int maxY = terrain.bounds().maxY();

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                PlacementSpec spec = cachedPlacementInCell(terrain, seed, gx, gz);
                if (spec == null) {
                    continue;
                }
                if (spec.maxX() < minX || spec.minX() > maxX || spec.maxZ() < minZ || spec.minZ() > maxZ) {
                    continue;
                }
                emitExactVoxels(terrain, spec, minX, minZ, maxX, maxZ, minY, maxY, sink);
            }
        }
    }

    /**
     * Places a Tree Studio preview sample of a wind-broken structure aligned along {@code +X} (wind direction).
     * When user-built custom {@code .nbt} structures exist, displays them on the corresponding plots as well.
     */
    public static void placeStudioSample(WorldGenLevel level, ChunkAccess chunk, BlockPos origin, int styleIndex, int row) {
        Library lib = library();
        Template tpl;
        int plotIdx = styleIndex * 4 + row;
        if (!lib.custom().isEmpty() && plotIdx < lib.custom().size()) {
            tpl = lib.custom().get(plotIdx);
        } else {
            List<Template> pool = !lib.bundled().isEmpty() ? lib.bundled() : lib.builtin();
            tpl = pool.get(Math.floorMod(styleIndex, pool.size()));
        }
        TreeShapes.Wood wood = switch (Math.floorMod(row, 4)) {
            case 1 -> TreeShapes.Wood.OAK;
            case 2 -> TreeShapes.Wood.BIRCH;
            case 3 -> TreeShapes.Wood.DARK_OAK;
            default -> TreeShapes.Wood.SPRUCE;
        };
        boolean remap = !tpl.fromCustomNbt() && !tpl.exactBlocks();

        int minX = chunk != null ? chunk.getPos().getMinBlockX() : Integer.MIN_VALUE;
        int maxX = chunk != null ? minX + 15 : Integer.MAX_VALUE;
        int minZ = chunk != null ? chunk.getPos().getMinBlockZ() : Integer.MIN_VALUE;
        int maxZ = chunk != null ? minZ + 15 : Integer.MAX_VALUE;
        int minY = chunk != null ? chunk.getMinY() : level.getMinY();
        int maxY = chunk != null ? chunk.getMaxY() : level.getMaxY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (BlockEntry entry : tpl.blocks()) {
            int bx = origin.getX() + entry.dx();
            int by = origin.getY() + entry.dy();
            int bz = origin.getZ() + entry.dz();
            if (bx < minX || bx > maxX || bz < minZ || bz > maxZ || by < minY || by > maxY) {
                continue;
            }
            BlockState st = remap ? remapBlockState(entry.state(), wood) : entry.state();
            pos.set(bx, by, bz);
            if (chunk != null) {
                chunk.setBlockState(pos, st);
            } else {
                level.setBlock(pos, st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }

    /**
     * Scans all non-air blocks built inside a Tree Studio plot and writes a standard Minecraft {@code .nbt}
     * structure file with exact {@code anchor} coordinates relative to {@code (centerX, baseY, centerZ)}.
     */
    public static ExportResult exportPlotToNbt(
        ServerLevel level,
        int minX,
        int minZ,
        int plotSize,
        int baseY,
        int centerX,
        int centerZ,
        String category,
        String name
    ) throws IOException {
        String safeCategory = sanitizeName(category);
        String safeName = sanitizeName(name);
        if (safeCategory.isEmpty() || safeName.isEmpty()) {
            throw new IllegalArgumentException("Имя должно содержать только латиницу, цифры, '_' или '-'.");
        }
        int maxY = Math.min(level.getMaxY(), baseY + 48);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        int loX = Integer.MAX_VALUE, hiX = Integer.MIN_VALUE;
        int loY = Integer.MAX_VALUE, hiY = Integer.MIN_VALUE;
        int loZ = Integer.MAX_VALUE, hiZ = Integer.MIN_VALUE;
        List<BlockEntry> captured = new ArrayList<>();

        for (int y = baseY; y <= maxY; y++) {
            for (int dz = 0; dz < plotSize; dz++) {
                int wx = minX;
                int wz = minZ + dz;
                for (int dx = 0; dx < plotSize; dx++) {
                    int bx = wx + dx;
                    BlockState state = level.getBlockState(cursor.set(bx, y, wz));
                    if (state.isAir() || state.is(Blocks.STRUCTURE_VOID) || state.is(Blocks.BARRIER)) {
                        continue;
                    }
                    if (state.hasProperty(BlockStateProperties.PERSISTENT)) {
                        state = state.setValue(BlockStateProperties.PERSISTENT, true);
                    }
                    int rdx = bx - centerX;
                    int rdy = y - baseY;
                    int rdz = wz - centerZ;
                    captured.add(new BlockEntry(rdx, rdy, rdz, state));
                    if (rdx < loX) loX = rdx;
                    if (rdx > hiX) hiX = rdx;
                    if (rdy < loY) loY = rdy;
                    if (rdy > hiY) hiY = rdy;
                    if (rdz < loZ) loZ = rdz;
                    if (rdz > hiZ) hiZ = rdz;
                }
            }
        }
        if (captured.isEmpty()) {
            throw new IllegalStateException("На площадке нет ни одного блока для экспорта.");
        }

        CompoundTag root = buildStructureNbt(captured, loX, hiX, loY, hiY, loZ, hiZ);
        int sizeX = hiX - loX + 1;
        int sizeY = hiY - loY + 1;
        int sizeZ = hiZ - loZ + 1;

        Path dir = categoryDir(safeCategory).normalize();
        Files.createDirectories(dir);
        Path realDir = dir.toRealPath();
        Path target = realDir.resolve(safeName + ".nbt").normalize();
        if (!target.startsWith(realDir) || Files.isSymbolicLink(target)) {
            throw new IllegalArgumentException("Некорректный путь файла.");
        }
        NbtIo.writeCompressed(root, target);

        if (CATEGORY_WINDBROKEN.equals(safeCategory)) {
            reloadCustomStructures();
        }
        return new ExportResult(target, captured.size(), sizeX, sizeY, sizeZ);
    }

    static CompoundTag buildStructureNbt(
        List<BlockEntry> captured, int loX, int hiX, int loY, int hiY, int loZ, int hiZ
    ) {
        int sizeX = hiX - loX + 1;
        int sizeY = hiY - loY + 1;
        int sizeZ = hiZ - loZ + 1;
        int anchorX = -loX;
        int anchorY = -loY;
        int anchorZ = -loZ;

        CompoundTag root = new CompoundTag();
        ListTag sizeTag = new ListTag();
        sizeTag.add(IntTag.valueOf(sizeX));
        sizeTag.add(IntTag.valueOf(sizeY));
        sizeTag.add(IntTag.valueOf(sizeZ));
        root.put("size", sizeTag);

        ListTag anchorTag = new ListTag();
        anchorTag.add(IntTag.valueOf(anchorX));
        anchorTag.add(IntTag.valueOf(anchorY));
        anchorTag.add(IntTag.valueOf(anchorZ));
        root.put("anchor", anchorTag);

        Map<BlockState, Integer> paletteIndex = new LinkedHashMap<>();
        ListTag paletteTag = new ListTag();
        ListTag blocksTag = new ListTag();
        for (BlockEntry entry : captured) {
            Integer idx = paletteIndex.get(entry.state());
            if (idx == null) {
                idx = paletteIndex.size();
                paletteIndex.put(entry.state(), idx);
                paletteTag.add(NbtUtils.writeBlockState(entry.state()));
            }
            CompoundTag blockTag = new CompoundTag();
            ListTag posTag = new ListTag();
            posTag.add(IntTag.valueOf(entry.dx() - loX));
            posTag.add(IntTag.valueOf(entry.dy() - loY));
            posTag.add(IntTag.valueOf(entry.dz() - loZ));
            blockTag.put("pos", posTag);
            blockTag.putInt("state", idx);
            blocksTag.add(blockTag);
        }
        root.put("palette", paletteTag);
        root.put("blocks", blocksTag);
        root.put("entities", new ListTag());
        return root;
    }

    /** Reads and validates a previously exported {@code .nbt} template without touching world blocks. */
    public static Template loadExportedTemplate(String category, String name) throws IOException {
        String safeCategory = sanitizeName(category);
        String safeName = sanitizeName(name);
        if (safeCategory.isEmpty() || safeName.isEmpty()) {
            throw new IllegalArgumentException("Некорректное имя структуры.");
        }
        Path dir = categoryDir(safeCategory).normalize();
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Файл не найден: " + safeCategory + "/" + safeName + ".nbt");
        }
        Path realDir = dir.toRealPath();
        Path file = realDir.resolve(safeName + ".nbt").normalize();
        if (!file.startsWith(realDir) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Файл не найден: " + file.getFileName());
        }
        Template tpl = readNbtFile(file, true);
        if (tpl == null || tpl.blocks().length == 0) {
            throw new IOException("Структура пуста или повреждена: " + file.getFileName());
        }
        return tpl;
    }

    /** Places a pre-validated {@link Template} onto a Tree Studio plot centered on {@code origin}. */
    public static int placeTemplateOnPlot(ServerLevel level, BlockPos origin, Template tpl) {
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int placed = 0;
        for (BlockEntry entry : tpl.blocks()) {
            int by = origin.getY() + entry.dy();
            if (by < level.getMinY() || by > level.getMaxY()) {
                continue;
            }
            pos.set(origin.getX() + entry.dx(), by, origin.getZ() + entry.dz());
            level.setBlock(pos, entry.state(), flags);
            placed++;
        }
        return placed;
    }

    /** Loads a previously exported {@code .nbt} structure onto a Tree Studio plot centered on {@code origin}. */
    public static int loadNbtToPlot(ServerLevel level, BlockPos origin, String category, String name) throws IOException {
        Template tpl = loadExportedTemplate(category, name);
        return placeTemplateOnPlot(level, origin, tpl);
    }

    /** Gives the player a curated StrataFront custom wood/bark/branch/leaf kit for building in Tree Studio. */
    public static boolean giveBuilderKit(ServerPlayer player, String woodId) {
        TreeShapes.Wood wood = parseWoodId(woodId);
        if (wood == null) {
            return false;
        }
        List<ItemStack> kit = new ArrayList<>(9);
        kit.add(new ItemStack(baseLogBlock(wood)));
        kit.add(new ItemStack(WoodParts.bark(wood, Axis.Y).getBlock()));
        kit.add(new ItemStack(SizedWoodParts.barkLog(wood, SizedWoodParts.Width.THIN, Axis.Y).getBlock()));
        kit.add(new ItemStack(SizedWoodParts.barkLog(wood, SizedWoodParts.Width.SMALL, Axis.Y).getBlock()));
        kit.add(new ItemStack(SizedWoodParts.barkLog(wood, SizedWoodParts.Width.LARGE, Axis.Y).getBlock()));
        kit.add(new ItemStack(WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB).getBlock()));
        kit.add(new ItemStack(WoodParts.state(wood, 0, TreeShapes.Part.LOWER_NORTH).getBlock()));
        kit.add(new ItemStack(WoodParts.verticalSlab(wood, Direction.NORTH).getBlock()));
        kit.add(new ItemStack(baseLeavesBlock(wood)));

        for (int i = 0; i < kit.size(); i++) {
            ItemStack stack = kit.get(i);
            if (!stack.isEmpty()) {
                player.getInventory().setItem(i, stack);
            }
        }
        player.inventoryMenu.broadcastChanges();
        return true;
    }

    private static Block baseLogBlock(TreeShapes.Wood wood) {
        return switch (wood) {
            case BIRCH -> Blocks.BIRCH_LOG;
            case SPRUCE, LARCH -> Blocks.SPRUCE_LOG;
            case JUNGLE -> Blocks.JUNGLE_LOG;
            case ACACIA -> Blocks.ACACIA_LOG;
            case DARK_OAK, ALDER -> Blocks.DARK_OAK_LOG;
            case MANGROVE -> Blocks.MANGROVE_LOG;
            case CHERRY -> Blocks.CHERRY_LOG;
            case PALE_OAK -> Blocks.PALE_OAK_LOG;
            case POPLAR -> Blocks.POPLAR_LOG;
            default -> Blocks.OAK_LOG;
        };
    }

    private static Block baseLeavesBlock(TreeShapes.Wood wood) {
        return switch (wood) {
            case BIRCH -> Blocks.BIRCH_LEAVES;
            case SPRUCE, LARCH -> Blocks.SPRUCE_LEAVES;
            case JUNGLE -> Blocks.JUNGLE_LEAVES;
            case ACACIA -> Blocks.ACACIA_LEAVES;
            case DARK_OAK, ALDER -> Blocks.DARK_OAK_LEAVES;
            case MANGROVE -> Blocks.MANGROVE_LEAVES;
            case CHERRY -> Blocks.CHERRY_LEAVES;
            case PALE_OAK -> Blocks.PALE_OAK_LEAVES;
            case POPLAR -> Blocks.ORANGE_POPLAR_LEAVES;
            case AZALEA -> Blocks.AZALEA_LEAVES;
            default -> Blocks.OAK_LEAVES;
        };
    }

    private static TreeShapes.Wood parseWoodId(String id) {
        if (id == null) {
            return null;
        }
        return switch (id.toLowerCase(Locale.ROOT)) {
            case "oak" -> TreeShapes.Wood.OAK;
            case "birch" -> TreeShapes.Wood.BIRCH;
            case "spruce" -> TreeShapes.Wood.SPRUCE;
            case "jungle" -> TreeShapes.Wood.JUNGLE;
            case "acacia" -> TreeShapes.Wood.ACACIA;
            case "dark_oak" -> TreeShapes.Wood.DARK_OAK;
            case "mangrove" -> TreeShapes.Wood.MANGROVE;
            case "cherry" -> TreeShapes.Wood.CHERRY;
            case "pale_oak" -> TreeShapes.Wood.PALE_OAK;
            case "poplar" -> TreeShapes.Wood.POPLAR;
            case "azalea" -> TreeShapes.Wood.AZALEA;
            case "alder" -> TreeShapes.Wood.ALDER;
            case "larch" -> TreeShapes.Wood.LARCH;
            default -> null;
        };
    }

    // --- Deterministic Cell Resolution & Placement ---

    private static PlacementSpec cachedPlacementInCell(TerrainEngine terrain, long seed, int gx, int gz) {
        Library lib = library();
        int ver = lib.version();
        int slot = ((gx * 73856093) ^ (gz * 19349663) ^ (int) (seed ^ (seed >>> 32))) & CELL_CACHE_MASK;
        CachedCell cached = CELL_CACHE.get(slot);
        if (cached != null
            && cached.gx() == gx
            && cached.gz() == gz
            && cached.seed() == seed
            && cached.libraryVersion() == ver
            && cached.terrainRef().refersTo(terrain)) {
            return cached.spec();
        }
        PlacementSpec computed = resolvePlacementInCell(terrain, seed, gx, gz, lib);
        CELL_CACHE.set(slot, new CachedCell(new WeakReference<>(terrain), seed, gx, gz, ver, computed));
        return computed;
    }

    private static PlacementSpec resolvePlacementInCell(TerrainEngine terrain, long seed, int gx, int gz, Library lib) {
        long bits = TerrainNoise.hash(seed ^ 0x57494E4442524B4EL, gx, gz);
        int ax = gx * GRID + 14 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1L)) * (GRID - 28));
        int az = gz * GRID + 14 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2L)) * (GRID - 28));

        TerrainEngine.Column col = terrain.sample(ax, az);
        int anchorY = col.height();
        if (col.waterLevel() > anchorY
            || col.river()
            || col.lake()
            || col.underground().present()
            || col.slope() > 0.54
            || anchorY + 18 >= terrain.bounds().maxY()) {
            return null;
        }

        BiomeKind biome = col.biome();
        TreeShapes.Wood localWood = biomeWood(biome, col, bits);
        if (localWood == null) {
            return null;
        }

        boolean alpineSnow = anchorY >= 138 && ColumnBlocks.isSnowSurface(terrain, seed, col, ax, az);
        if (!alpineSnow && !ColumnBlocks.isTreePlantableSurface(terrain, seed, col, ax, az, false)) {
            return null;
        }

        double forestDensity = Math.clamp(terrain.settings().landscape().forestDensity(), 0.0, 3.0);
        boolean windsweptRidge = alpineSnow || anchorY >= 195 || col.slope() >= 0.24 || col.coastalDrop() > 0.0;
        double baseChance = windsweptRidge ? 0.34 : 0.14;
        double chance = Math.min(0.65, baseChance * Math.sqrt(Math.max(0.25, forestDensity)));
        if (TerrainNoise.unit(bits) >= chance) {
            return null;
        }

        if (terrain.hasWonderNear(ax, az)
            || terrain.wonderSuppressesTrees(ax, az, col)
            || terrain.microgeomorphology().blocksTreeAt(ax, az)
            || HighlandTerraceDecorator.blocksTreeAt(terrain, seed, ax, az)
            || RiverBridgeDecorator.blocksTreeAt(terrain, col, seed, ax, az)
            || MountainWaterfalls.carvesColumn(terrain, seed, ax, az)) {
            return null;
        }

        Template template = pickTemplate(lib, localWood, windsweptRidge, bits);
        if (template == null || template.blocks().length == 0) {
            return null;
        }

        // Align with RegionalClimate wind, avoiding pointing directly uphill into steep walls
        double wx = RegionalClimate.windDirX(seed, ax, az);
        double wz = RegionalClimate.windDirZ(seed, ax, az);
        int reach = Math.max(4, Math.min(10, Math.max(Math.abs(template.maxDx()), Math.abs(template.minDx()))));

        Rotation chosen = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int r = 0; r < 4; r++) {
            int dx = ROT_DIR_X[r];
            int dz = ROT_DIR_Z[r];
            int tipX = ax + dx * reach;
            int tipZ = az + dz * reach;
            TerrainEngine.Column tipCol = terrain.sample(tipX, tipZ);
            if (tipCol.waterLevel() > tipCol.height() || tipCol.river() || tipCol.lake()) {
                continue;
            }
            int dH = tipCol.height() - anchorY;
            // Never bury the fallen crown straight into a wall (> +2b) or hang it off a cliff (< -4b)
            if (dH > 2 || dH < -4) {
                continue;
            }
            double windDot = dx * wx + dz * wz;
            double levelPenalty = Math.abs(dH) * 0.18;
            double score = windDot - levelPenalty;
            if (score > bestScore) {
                bestScore = score;
                chosen = ROTATIONS[r];
            }
        }
        if (chosen == null) {
            return null;
        }

        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        int[] cornersX = {template.minDx(), template.maxDx()};
        int[] cornersZ = {template.minDz(), template.maxDz()};
        for (int cx : cornersX) {
            for (int cz : cornersZ) {
                int rx = rotateX(cx, cz, chosen);
                int rz = rotateZ(cx, cz, chosen);
                if (ax + rx < minX) minX = ax + rx;
                if (ax + rx > maxX) maxX = ax + rx;
                if (az + rz < minZ) minZ = az + rz;
                if (az + rz > maxZ) maxZ = az + rz;
            }
        }
        return new PlacementSpec(ax, anchorY, az, chosen, localWood, template, minX, maxX, minZ, maxZ);
    }

    private static Template pickTemplate(Library lib, TreeShapes.Wood wood, boolean windsweptRidge, long bits) {
        // 1. Prefer user-exported custom .nbt structures (species-specific first, then generic remappable)
        if (!lib.custom().isEmpty()) {
            Template picked = pickFromList(lib.custom(), wood, bits);
            if (picked != null) {
                return picked;
            }
        }
        // 2. Next prefer bundled .nbt resources in data/stratafront_wgo/structure/windbroken/
        if (!lib.bundled().isEmpty()) {
            Template picked = pickFromList(lib.bundled(), wood, bits);
            if (picked != null) {
                return picked;
            }
        }
        // 3. Built-in procedural starter wind-broken structures
        List<Template> builtin = lib.builtin();
        if (builtin.isEmpty()) {
            return null;
        }
        if (windsweptRidge && builtin.size() >= 4) {
            // Favor shattered snags and mountain windbreaks (indices 0, 1, 3) on exposed alpine ridges
            int pick = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 9L), 3L);
            return builtin.get(pick == 2 ? 3 : pick);
        }
        int idx = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 9L), builtin.size());
        return builtin.get(idx);
    }

    private static Template pickFromList(List<Template> pool, TreeShapes.Wood wood, long bits) {
        List<Template> exactSpecies = null;
        List<Template> generic = null;
        for (int i = 0; i < pool.size(); i++) {
            Template t = pool.get(i);
            if (t.speciesFilter() == wood) {
                if (exactSpecies == null) exactSpecies = new ArrayList<>();
                exactSpecies.add(t);
            } else if (t.speciesFilter() == null) {
                if (generic == null) generic = new ArrayList<>();
                generic.add(t);
            }
        }
        List<Template> chosen = (exactSpecies != null && !exactSpecies.isEmpty()) ? exactSpecies : generic;
        if (chosen == null || chosen.isEmpty()) {
            return null;
        }
        return chosen.get((int) Long.remainderUnsigned(TerrainNoise.mix(bits + 11L), chosen.size()));
    }

    private static TreeShapes.Wood biomeWood(BiomeKind biome, TerrainEngine.Column col, long bits) {
        return switch (biome) {
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SNOWY_PLAINS,
                 JAGGED_PEAKS, FROZEN_PEAKS, ALPINE_CRAGS, ALPINE_VALLEY,
                 SHIELD, YOSEMITE_VALLEY, YELLOWSTONE_BASIN -> TreeShapes.Wood.SPRUCE;
            case LARCH_WOODLAND -> TreeShapes.Wood.LARCH;
            case BIRCH_FOREST -> TreeShapes.Wood.BIRCH;
            case DARK_FOREST -> TreeShapes.Wood.DARK_OAK;
            case ALDER_CARR -> TreeShapes.Wood.ALDER;
            case FOREST, FLOWER_FOREST, MEADOW, PLAINS, PRAIRIE, DAPPLED_FOREST ->
                (bits & 3L) == 0L ? TreeShapes.Wood.BIRCH : TreeShapes.Wood.OAK;
            case CHERRY_GROVE -> TreeShapes.Wood.CHERRY;
            case SAVANNA, TALLGRASS_SAVANNA -> TreeShapes.Wood.ACACIA;
            case JUNGLE, BAMBOO_JUNGLE -> TreeShapes.Wood.JUNGLE;
            default -> col.height() >= 150 && col.temperature() < -0.25 ? TreeShapes.Wood.SPRUCE : null;
        };
    }

    private static void renderIntoChunk(
        ChunkAccess chunk,
        TerrainEngine terrain,
        PlacementSpec spec,
        int x0,
        int z0,
        int x1,
        int z1,
        BlockPos.MutableBlockPos pos
    ) {
        Template tpl = spec.template();
        boolean remap = !tpl.exactBlocks() && tpl.speciesFilter() == null;
        int minY = chunk.getMinY() + 1;
        int maxY = chunk.getMaxY() - 1;
        int baseY = spec.anchorY() + 1;
        BlockState supportBark = WoodParts.bark(spec.localWood(), Axis.Y);

        for (BlockEntry entry : tpl.blocks()) {
            int bx = spec.anchorX() + rotateX(entry.dx(), entry.dz(), spec.rotation());
            int bz = spec.anchorZ() + rotateZ(entry.dx(), entry.dz(), spec.rotation());
            int by = baseY + entry.dy();
            if (bx < x0 || bx > x1 || bz < z0 || bz > z1 || by < minY || by > maxY) {
                continue;
            }
            BlockState state = entry.state().rotate(spec.rotation());
            if (remap) {
                state = remapBlockState(state, spec.localWood());
            }
            pos.set(bx, by, bz);
            BlockState prev = chunk.getBlockState(pos);
            boolean leaves = isLeavesBlock(state);
            if (!isReplaceable(prev) && !(isLeavesBlock(prev) && !leaves)) {
                continue;
            }
            chunk.setBlockState(pos, state);

            // Ground support under dy == 0 structural blocks so wind-broken trunks never float on slopes
            if (entry.dy() == 0 && !leaves && state.isSolid()) {
                int localGround = terrain.sample(bx, bz).height();
                int gap = by - 1 - localGround;
                if (gap > 0 && gap <= 4) {
                    BlockState fill = (state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.MOSS_BLOCK))
                        ? Blocks.COARSE_DIRT.defaultBlockState()
                        : supportBark;
                    for (int dy = 1; dy <= gap; dy++) {
                        int py = by - dy;
                        if (py < minY) break;
                        pos.set(bx, py, bz);
                        if (isReplaceable(chunk.getBlockState(pos))) {
                            chunk.setBlockState(pos, fill);
                        }
                    }
                }
            }
        }
    }

    private static void emitExactVoxels(
        TerrainEngine terrain,
        PlacementSpec spec,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int minY,
        int maxY,
        VoxelSink sink
    ) {
        Template tpl = spec.template();
        boolean remap = !tpl.exactBlocks() && tpl.speciesFilter() == null;
        int baseY = spec.anchorY() + 1;
        BlockState supportBark = WoodParts.bark(spec.localWood(), Axis.Y);

        for (BlockEntry entry : tpl.blocks()) {
            int bx = spec.anchorX() + rotateX(entry.dx(), entry.dz(), spec.rotation());
            int bz = spec.anchorZ() + rotateZ(entry.dx(), entry.dz(), spec.rotation());
            int by = baseY + entry.dy();
            if (bx < minX || bx > maxX || bz < minZ || bz > maxZ || by < minY || by >= maxY) {
                continue;
            }
            BlockState state = entry.state().rotate(spec.rotation());
            if (remap) {
                state = remapBlockState(state, spec.localWood());
            }
            boolean leaves = isLeavesBlock(state);
            sink.accept(bx, by, bz, state, leaves);

            if (entry.dy() == 0 && !leaves && state.isSolid()) {
                int localGround = terrain.sample(bx, bz).height();
                int gap = by - 1 - localGround;
                if (gap > 0 && gap <= 4) {
                    BlockState fill = (state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.MOSS_BLOCK))
                        ? Blocks.COARSE_DIRT.defaultBlockState()
                        : supportBark;
                    for (int dy = 1; dy <= gap; dy++) {
                        int py = by - dy;
                        if (py >= minY && py < maxY) {
                            sink.accept(bx, py, bz, fill, false);
                        }
                    }
                }
            }
        }
    }

    private static boolean isLeavesBlock(BlockState state) {
        if (state.getBlock() instanceof LeavesBlock) {
            return true;
        }
        try {
            return state.is(BlockTags.LEAVES);
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    private static boolean isReplaceable(BlockState state) {
        if (state.isAir() || state.is(Blocks.SNOW) || state.canBeReplaced() || isLeavesBlock(state)) {
            return true;
        }
        try {
            return state.is(BlockTags.REPLACEABLE) || state.is(BlockTags.FLOWERS);
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    private static boolean overlapsStructure(PlacementSpec spec, List<BoundingBox> boxes) {
        if (boxes == null || boxes.isEmpty()) {
            return false;
        }
        int pad = 4;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (spec.maxX() + pad >= b.minX() && spec.minX() - pad <= b.maxX()
                && spec.maxZ() + pad >= b.minZ() && spec.minZ() - pad <= b.maxZ()
                && spec.anchorY() + 12 >= b.minY() && spec.anchorY() - 4 <= b.maxY()) {
                return true;
            }
        }
        return false;
    }

    private static int rotateX(int dx, int dz, Rotation rot) {
        return switch (rot) {
            case CLOCKWISE_90 -> -dz;
            case CLOCKWISE_180 -> -dx;
            case COUNTERCLOCKWISE_90 -> dz;
            default -> dx;
        };
    }

    private static int rotateZ(int dx, int dz, Rotation rot) {
        return switch (rot) {
            case CLOCKWISE_90 -> dx;
            case CLOCKWISE_180 -> -dz;
            case COUNTERCLOCKWISE_90 -> -dx;
            default -> dz;
        };
    }

    // --- Wood Remapping ---

    static BlockState remapBlockState(BlockState source, TreeShapes.Wood targetWood) {
        if (source == null || targetWood == null) {
            return source;
        }
        RemapKey key = new RemapKey(source, targetWood);
        BlockState cached = REMAP_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        BlockState mapped = computeRemap(source, targetWood);
        if (REMAP_CACHE.size() < 4096) {
            REMAP_CACHE.put(key, mapped);
        }
        return mapped;
    }

    private static BlockState computeRemap(BlockState source, TreeShapes.Wood targetWood) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(source.getBlock());
        if (id == null) {
            return source;
        }
        String ns = id.getNamespace();
        if (!ns.equals("minecraft") && !ns.equals(Stratafront.ID)) {
            return source;
        }
        String path = id.getPath();
        String targetToken = woodToken(targetWood);
        for (String srcToken : WOOD_TOKENS) {
            int pos = findWholeToken(path, srcToken);
            if (pos >= 0) {
                if (srcToken.equals(targetToken)) {
                    return source;
                }
                String newPath = path.substring(0, pos) + targetToken + path.substring(pos + srcToken.length());
                Identifier newId = Identifier.fromNamespaceAndPath(ns, newPath);
                Optional<Block> replacement = BuiltInRegistries.BLOCK.getOptional(newId);
                if (replacement.isPresent()) {
                    return copyMatchingProperties(source, replacement.get().defaultBlockState());
                }
                return source;
            }
        }
        return source;
    }

    private static int findWholeToken(String path, String token) {
        int idx = path.indexOf(token);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || path.charAt(idx - 1) == '_';
            int end = idx + token.length();
            boolean rightOk = end == path.length() || path.charAt(end) == '_';
            if (leftOk && rightOk) {
                return idx;
            }
            idx = path.indexOf(token, idx + 1);
        }
        return -1;
    }

    private static String woodToken(TreeShapes.Wood wood) {
        return switch (wood) {
            case BIRCH -> "birch";
            case SPRUCE, LARCH -> "spruce";
            case JUNGLE -> "jungle";
            case ACACIA -> "acacia";
            case DARK_OAK, ALDER -> "dark_oak";
            case MANGROVE -> "mangrove";
            case CHERRY -> "cherry";
            case PALE_OAK -> "pale_oak";
            case POPLAR -> "poplar";
            default -> "oak";
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState copyMatchingProperties(BlockState from, BlockState to) {
        BlockState out = to;
        for (Property prop : from.getProperties()) {
            if (out.hasProperty(prop)) {
                out = out.setValue(prop, from.getValue(prop));
            }
        }
        return out;
    }

    // --- Library Loading (Custom NBT + Bundled NBT + Built-in Starters) ---

    private static Library library() {
        Library current = LIBRARY;
        if (current == null) {
            synchronized (WindBrokenTreeDecorator.class) {
                current = LIBRARY;
                if (current == null) {
                    current = loadLibrary(LIBRARY_VERSION.get());
                    LIBRARY = current;
                }
            }
        }
        return current;
    }

    private static Library loadLibrary(int version) {
        List<Template> custom = loadCustomDirectory();
        List<Template> bundled = loadBundledResources();
        List<Template> builtin = buildBuiltinTemplates();
        int maxReach = REACH;
        for (List<Template> pool : List.of(custom, bundled, builtin)) {
            for (Template t : pool) {
                int ext = Math.max(
                    Math.max(Math.abs(t.minDx()), Math.abs(t.maxDx())),
                    Math.max(Math.abs(t.minDz()), Math.abs(t.maxDz()))
                );
                if (ext > maxReach) {
                    maxReach = ext;
                }
            }
        }
        int searchReach = Math.clamp(maxReach, REACH, MAX_TEMPLATE_EXTENT);
        return new Library(version, searchReach, List.copyOf(custom), List.copyOf(bundled), List.copyOf(builtin));
    }

    private static List<Template> loadCustomDirectory() {
        Path dir = categoryDir(CATEGORY_WINDBROKEN);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        Path realDir;
        try {
            realDir = dir.toRealPath();
        } catch (IOException e) {
            Stratafront.LOGGER.warn("[StrataFront] Failed to resolve custom windbroken structures dir {}", dir, e);
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(realDir)) {
            stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".nbt"))
                .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .forEach(files::add);
        } catch (IOException e) {
            Stratafront.LOGGER.warn("[StrataFront] Failed to scan custom windbroken structures in {}", realDir, e);
            return List.of();
        }
        List<Template> loaded = new ArrayList<>(files.size());
        for (Path file : files) {
            Template tpl = readNbtFile(file, true);
            if (tpl != null && tpl.blocks().length > 0) {
                loaded.add(tpl);
            }
        }
        if (!loaded.isEmpty()) {
            Stratafront.LOGGER.info("[StrataFront] Loaded {} custom wind-broken tree structure(s) from {}", loaded.size(), dir);
        }
        return loaded;
    }

    private static List<Template> loadBundledResources() {
        String indexPath = "/data/" + Stratafront.ID + "/structure/" + CATEGORY_WINDBROKEN + "/index.txt";
        InputStream indexIn = WindBrokenTreeDecorator.class.getResourceAsStream(indexPath);
        if (indexIn == null) {
            return List.of();
        }
        List<Template> loaded = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(indexIn, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String safe = sanitizeName(trimmed);
                if (safe.isEmpty()) {
                    continue;
                }
                String res = "/data/" + Stratafront.ID + "/structure/" + CATEGORY_WINDBROKEN + "/" + safe + ".nbt";
                try (InputStream in = WindBrokenTreeDecorator.class.getResourceAsStream(res)) {
                    if (in != null) {
                        Template tpl = readNbtStream(safe, in, false);
                        if (tpl != null && tpl.blocks().length > 0) {
                            loaded.add(tpl);
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    Stratafront.LOGGER.warn("[StrataFront] Failed to read bundled wind-broken structure {}: {}", res, e.getMessage());
                }
            }
        } catch (IOException e) {
            Stratafront.LOGGER.warn("[StrataFront] Failed to read bundled wind-broken structure index {}: {}", indexPath, e.getMessage());
        }
        return loaded;
    }

    private static Template readNbtFile(Path file, boolean custom) {
        String id = sanitizeName(file.getFileName().toString());
        try (InputStream in = Files.newInputStream(file)) {
            return readNbtStream(id, in, custom);
        } catch (Exception e) {
            Stratafront.LOGGER.warn("[StrataFront] Failed to read wind-broken structure {}: {}", file.getFileName(), e.getMessage());
            return null;
        }
    }

    static Template readNbtStream(String id, InputStream in, boolean custom) throws IOException {
        CompoundTag root = NbtIo.readCompressed(in, NbtAccounter.create(MAX_NBT_BYTES));
        ListTag paletteTag = root.getListOrEmpty("palette");
        if (paletteTag.isEmpty() || paletteTag.size() > 1024) {
            return null;
        }
        BlockState[] palette = new BlockState[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) {
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, paletteTag.getCompoundOrEmpty(i));
            if (state.hasProperty(BlockStateProperties.PERSISTENT)) {
                state = state.setValue(BlockStateProperties.PERSISTENT, true);
            }
            palette[i] = state;
        }
        ListTag sizeTag = root.getListOrEmpty("size");
        int sx = sizeTag.size() >= 3 ? sizeTag.getInt(0).orElse(1) : 1;
        int sz = sizeTag.size() >= 3 ? sizeTag.getInt(2).orElse(1) : 1;

        ListTag anchorTag = root.getListOrEmpty("anchor");
        int anchorX = anchorTag.size() >= 3 ? anchorTag.getInt(0).orElse(sx / 2) : sx / 2;
        int anchorY = anchorTag.size() >= 3 ? anchorTag.getInt(1).orElse(0) : 0;
        int anchorZ = anchorTag.size() >= 3 ? anchorTag.getInt(2).orElse(sz / 2) : sz / 2;

        ListTag blocksTag = root.getListOrEmpty("blocks");
        if (blocksTag.size() > MAX_TEMPLATE_BLOCKS) {
            throw new IOException("Structure exceeds maximum block count (" + MAX_TEMPLATE_BLOCKS + ")");
        }
        List<BlockEntry> entries = new ArrayList<>(blocksTag.size());
        int minDx = Integer.MAX_VALUE, maxDx = Integer.MIN_VALUE;
        int minDz = Integer.MAX_VALUE, maxDz = Integer.MIN_VALUE;
        int minDy = Integer.MAX_VALUE, maxDy = Integer.MIN_VALUE;

        for (int i = 0; i < blocksTag.size(); i++) {
            CompoundTag bTag = blocksTag.getCompoundOrEmpty(i);
            int stateIdx = bTag.getInt("state").orElse(-1);
            if (stateIdx < 0 || stateIdx >= palette.length) {
                continue;
            }
            BlockState state = palette[stateIdx];
            if (state.isAir() || state.is(Blocks.STRUCTURE_VOID) || state.is(Blocks.BARRIER)) {
                continue;
            }
            ListTag posTag = bTag.getListOrEmpty("pos");
            if (posTag.size() < 3) {
                continue;
            }
            int dx = posTag.getInt(0).orElse(0) - anchorX;
            int dy = posTag.getInt(1).orElse(0) - anchorY;
            int dz = posTag.getInt(2).orElse(0) - anchorZ;
            if (Math.abs(dx) > MAX_TEMPLATE_EXTENT || Math.abs(dz) > MAX_TEMPLATE_EXTENT
                || dy < MAX_TEMPLATE_MIN_DY || dy > MAX_TEMPLATE_MAX_DY) {
                continue;
            }
            entries.add(new BlockEntry(dx, dy, dz, state));
            if (dx < minDx) minDx = dx;
            if (dx > maxDx) maxDx = dx;
            if (dz < minDz) minDz = dz;
            if (dz > maxDz) maxDz = dz;
            if (dy < minDy) minDy = dy;
            if (dy > maxDy) maxDy = dy;
        }
        if (entries.isEmpty()) {
            return null;
        }

        boolean exact = id.startsWith("exact_");
        TreeShapes.Wood speciesFilter = detectSpeciesPrefix(id);
        return new Template(
            id, speciesFilter, exact, custom, entries.toArray(BlockEntry[]::new),
            minDx, maxDx, minDz, maxDz, minDy, maxDy
        );
    }

    private static TreeShapes.Wood detectSpeciesPrefix(String id) {
        if (id.startsWith("dark_oak_")) return TreeShapes.Wood.DARK_OAK;
        if (id.startsWith("pale_oak_")) return TreeShapes.Wood.PALE_OAK;
        if (id.startsWith("spruce_")) return TreeShapes.Wood.SPRUCE;
        if (id.startsWith("oak_")) return TreeShapes.Wood.OAK;
        if (id.startsWith("birch_")) return TreeShapes.Wood.BIRCH;
        if (id.startsWith("acacia_")) return TreeShapes.Wood.ACACIA;
        if (id.startsWith("jungle_")) return TreeShapes.Wood.JUNGLE;
        if (id.startsWith("cherry_")) return TreeShapes.Wood.CHERRY;
        if (id.startsWith("poplar_")) return TreeShapes.Wood.POPLAR;
        if (id.startsWith("alder_")) return TreeShapes.Wood.ALDER;
        if (id.startsWith("larch_")) return TreeShapes.Wood.LARCH;
        return null;
    }

    // --- 5 Built-in Starter Wind-Broken Structures (oriented along +X wind direction) ---

    private static List<Template> buildBuiltinTemplates() {
        List<Template> out = new ArrayList<>(5);
        BlockState logY = Blocks.SPRUCE_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Axis.Y);
        BlockState logX = Blocks.SPRUCE_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Axis.X);
        BlockState logZ = Blocks.SPRUCE_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Axis.Z);
        BlockState barkY = WoodParts.bark(TreeShapes.Wood.SPRUCE, Axis.Y);
        BlockState bark075Y = SizedWoodParts.barkLog(TreeShapes.Wood.SPRUCE, SizedWoodParts.Width.SMALL, Axis.Y);
        BlockState bark075X = SizedWoodParts.barkLog(TreeShapes.Wood.SPRUCE, SizedWoodParts.Width.SMALL, Axis.X);
        BlockState bark05X = SizedWoodParts.barkLog(TreeShapes.Wood.SPRUCE, SizedWoodParts.Width.THIN, Axis.X);
        BlockState bark05Z = SizedWoodParts.barkLog(TreeShapes.Wood.SPRUCE, SizedWoodParts.Width.THIN, Axis.Z);
        BlockState slabLow = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_SLAB);
        BlockState stairW = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_WEST);
        BlockState stairE = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_EAST);
        BlockState stairN = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_NORTH);
        BlockState stairS = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_SOUTH);
        BlockState leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState rootedDirt = Blocks.ROOTED_DIRT.defaultBlockState();
        BlockState coarseDirt = Blocks.COARSE_DIRT.defaultBlockState();

        // 0: Snapped Stump + Fallen Top ("Слом пня")
        {
            List<BlockEntry> b = new ArrayList<>();
            b.add(new BlockEntry(0, 0, 0, barkY));
            b.add(new BlockEntry(0, 1, 0, logY));
            b.add(new BlockEntry(0, 2, 0, logY));
            b.add(new BlockEntry(0, 3, 0, bark075Y));
            b.add(new BlockEntry(0, 4, 0, stairW));
            b.add(new BlockEntry(-1, 0, 0, stairE));
            b.add(new BlockEntry(0, 0, -1, slabLow));
            b.add(new BlockEntry(0, 0, 1, stairN));
            // Detached broken upper section resting on the ground downwind (+X)
            b.add(new BlockEntry(2, 0, 0, logX));
            b.add(new BlockEntry(3, 0, 0, logX));
            b.add(new BlockEntry(4, 0, 0, bark075X));
            b.add(new BlockEntry(5, 0, 0, bark05X));
            b.add(new BlockEntry(4, 0, 1, bark05Z));
            b.add(new BlockEntry(4, 1, 0, leaves));
            b.add(new BlockEntry(5, 1, 0, leaves));
            b.add(new BlockEntry(5, 0, -1, leaves));
            b.add(new BlockEntry(6, 0, 0, leaves));
            out.add(packBuiltin("builtin_snag_stump", b));
        }

        // 1: Hinged Wind-Snapped Trunk ("Слом со стволом")
        {
            List<BlockEntry> b = new ArrayList<>();
            b.add(new BlockEntry(0, 0, 0, barkY));
            b.add(new BlockEntry(0, 1, 0, logY));
            b.add(new BlockEntry(0, 2, 0, bark075Y));
            b.add(new BlockEntry(-1, 0, 0, stairE));
            b.add(new BlockEntry(0, 0, -1, stairS));
            b.add(new BlockEntry(0, 0, 1, slabLow));
            // Hinged sloping trunk falling downwind onto the ground
            b.add(new BlockEntry(1, 2, 0, bark075X));
            b.add(new BlockEntry(2, 1, 0, logX));
            b.add(new BlockEntry(3, 1, 0, logX));
            b.add(new BlockEntry(4, 0, 0, logX));
            b.add(new BlockEntry(5, 0, 0, bark075X));
            b.add(new BlockEntry(6, 0, 0, bark05X));
            b.add(new BlockEntry(4, 1, 0, leaves));
            b.add(new BlockEntry(5, 1, 0, leaves));
            b.add(new BlockEntry(5, 0, 1, leaves));
            b.add(new BlockEntry(5, 0, -1, leaves));
            b.add(new BlockEntry(6, 1, 0, leaves));
            b.add(new BlockEntry(6, 0, 1, leaves));
            b.add(new BlockEntry(7, 0, 0, leaves));
            out.add(packBuiltin("builtin_snapped_trunk", b));
        }

        // 2: Uprooted Windthrow with Root-Plate ("Выворотень")
        {
            List<BlockEntry> b = new ArrayList<>();
            // Upended root plate mound on windward side
            b.add(new BlockEntry(-1, 0, 0, rootedDirt));
            b.add(new BlockEntry(-1, 1, 0, rootedDirt));
            b.add(new BlockEntry(-1, 0, -1, coarseDirt));
            b.add(new BlockEntry(-1, 0, 1, moss));
            b.add(new BlockEntry(-1, 1, 1, stairW));
            b.add(new BlockEntry(0, 0, -1, stairS));
            b.add(new BlockEntry(0, 0, 1, stairN));
            b.add(new BlockEntry(0, 1, 0, barkY));
            b.add(new BlockEntry(0, 0, 0, barkY));
            // Long downed tapered trunk lying flat along +X
            b.add(new BlockEntry(1, 0, 0, logX));
            b.add(new BlockEntry(2, 0, 0, logX));
            b.add(new BlockEntry(3, 0, 0, logX));
            b.add(new BlockEntry(4, 0, 0, bark075X));
            b.add(new BlockEntry(5, 0, 0, bark075X));
            b.add(new BlockEntry(6, 0, 0, bark05X));
            b.add(new BlockEntry(7, 0, 0, bark05X));
            b.add(new BlockEntry(2, 1, 0, moss));
            b.add(new BlockEntry(5, 0, -1, bark05Z));
            b.add(new BlockEntry(6, 1, 0, leaves));
            b.add(new BlockEntry(7, 0, 1, leaves));
            b.add(new BlockEntry(7, 0, -1, leaves));
            b.add(new BlockEntry(8, 0, 0, leaves));
            out.add(packBuiltin("builtin_uprooted_windthrow", b));
        }

        // 3: Storm-Shattered Alpine Snag ("Горный слом")
        {
            List<BlockEntry> b = new ArrayList<>();
            b.add(new BlockEntry(0, 0, 0, barkY));
            b.add(new BlockEntry(0, 1, 0, logY));
            b.add(new BlockEntry(0, 2, 0, logY));
            b.add(new BlockEntry(0, 3, 0, logY));
            b.add(new BlockEntry(0, 4, 0, bark075Y));
            b.add(new BlockEntry(0, 5, 0, stairW));
            b.add(new BlockEntry(-1, 0, 0, slabLow));
            b.add(new BlockEntry(1, 0, 0, stairW));
            // Remaining leeward broken branch stubs
            b.add(new BlockEntry(1, 3, 0, bark05X));
            b.add(new BlockEntry(2, 3, 0, leaves));
            b.add(new BlockEntry(1, 4, 0, leaves));
            b.add(new BlockEntry(0, 3, 1, bark05Z));
            b.add(new BlockEntry(0, 3, 2, leaves));
            // Broken spire resting downwind
            b.add(new BlockEntry(3, 0, 0, bark075X));
            b.add(new BlockEntry(4, 0, 0, bark05X));
            b.add(new BlockEntry(5, 0, 0, leaves));
            b.add(new BlockEntry(4, 1, 0, leaves));
            out.add(packBuiltin("builtin_alpine_shattered", b));
        }

        // 4: Crossed Storm Blowdown ("Бурелом")
        {
            List<BlockEntry> b = new ArrayList<>();
            b.add(new BlockEntry(0, 0, 0, barkY));
            b.add(new BlockEntry(0, 1, 0, logY));
            b.add(new BlockEntry(0, 2, 0, stairW));
            b.add(new BlockEntry(-1, 0, 0, stairE));
            // Primary fallen trunk along +X
            b.add(new BlockEntry(1, 0, 0, logX));
            b.add(new BlockEntry(2, 0, 0, logX));
            b.add(new BlockEntry(3, 0, 0, bark075X));
            b.add(new BlockEntry(4, 0, 0, bark05X));
            // Secondary crossed fallen trunk resting over the first
            b.add(new BlockEntry(2, 0, -2, barkY));
            b.add(new BlockEntry(2, 0, -1, logZ));
            b.add(new BlockEntry(2, 1, 0, logZ));
            b.add(new BlockEntry(2, 1, 1, bark075X));
            b.add(new BlockEntry(3, 0, 1, bark05X));
            b.add(new BlockEntry(4, 0, 1, leaves));
            b.add(new BlockEntry(5, 0, 0, leaves));
            b.add(new BlockEntry(3, 1, 0, moss));
            out.add(packBuiltin("builtin_storm_blowdown", b));
        }
        return out;
    }

    private static Template packBuiltin(String id, List<BlockEntry> entries) {
        int minDx = Integer.MAX_VALUE, maxDx = Integer.MIN_VALUE;
        int minDz = Integer.MAX_VALUE, maxDz = Integer.MIN_VALUE;
        int minDy = Integer.MAX_VALUE, maxDy = Integer.MIN_VALUE;
        for (BlockEntry e : entries) {
            if (e.dx() < minDx) minDx = e.dx();
            if (e.dx() > maxDx) maxDx = e.dx();
            if (e.dz() < minDz) minDz = e.dz();
            if (e.dz() > maxDz) maxDz = e.dz();
            if (e.dy() < minDy) minDy = e.dy();
            if (e.dy() > maxDy) maxDy = e.dy();
        }
        return new Template(
            id, null, false, false, entries.toArray(BlockEntry[]::new),
            minDx, maxDx, minDz, maxDz, minDy, maxDy
        );
    }
}
