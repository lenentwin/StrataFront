package dev.stratafront.compat.sgvk;

import dev.stratafront.Stratafront;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.IdentityHashMap;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Dynamic, zero-compile-dependency runtime reflection bridge to SeedGen Vulkanite (SGVK).
 *
 * <p>Discovers all SGVK runtime handles dynamically from the public {@code mobius.sgvulkanite.SGVulkanite}
 * entry point using pure structural and behavioral reflection with zero compile-time dependency
 * and zero hardcoded internal symbol names.</p>
 */
public final class SgvkReflect {
    private static final String SGVK_MAIN_CLASS = "mobius.sgvulkanite.SGVulkanite";
    private static volatile SgvkReflect cachedDefault;
    private static volatile boolean defaultProbed;

    public final Class<?> sgVulkaniteClass;
    public final MethodHandle sessionGetter;
    public final MethodHandle sideSessionsGetter;
    public final MethodHandle configGetter;
    public final Field configCavesField;

    public final Class<?> lodSessionClass;
    public final Field sessionGeneratorField;
    public final Field sessionFastPathField;
    public final Field sessionBiomesField;
    public final Method sessionGenLevelMethod;
    public final Method sessionRemakeAllTilesMethod;

    public final Class<?> terrainSourceInterface;
    public final Class<?> columnBufferClass;
    public final Class<?> blockVisualCatalogClass;
    public final Class<?> biomeTintPaletteClass;

    // ColumnBuffer fields & hot-path MethodHandles
    public final Field colMinY;
    public final Field colMaxY;
    public final Field colOriginX;
    public final Field colOriginZ;
    public final Field colLodLevel;
    public final Field colStride;
    public final MethodHandle colIsLocked;
    public final MethodHandle colAppendSpan;
    public final MethodHandle colReset;
    public final MethodHandle colFinish;

    // BlockIds.idFor(BlockState) -> int
    public final Class<?> blockIdsInterface;
    public final MethodHandle blockIdFor;

    // BiomeTintPalette methods & source field
    public final Field tintSourceField;
    public final Class<?> tintApiInterface;
    public final MethodHandle biomeBaseSlot;
    public final MethodHandle biomePlaceSlot;
    public final MethodHandle biomeDirectSlot;

    private SgvkReflect(ClassLoader loader) throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();

        this.sgVulkaniteClass = Class.forName(SGVK_MAIN_CLASS, false, loader);
        Method sessionM = this.sgVulkaniteClass.getMethod("session");
        this.sessionGetter = lookup.unreflect(sessionM);
        Method sidesM = findMethodOrNull(this.sgVulkaniteClass, "sideSessions");
        this.sideSessionsGetter = sidesM != null ? lookup.unreflect(sidesM) : null;
        Method configM = findMethodOrNull(this.sgVulkaniteClass, "config");
        this.configGetter = configM != null ? lookup.unreflect(configM) : null;
        this.configCavesField = configM != null ? findPublicField(configM.getReturnType(), "caves") : null;

        this.lodSessionClass = sessionM.getReturnType();
        this.sessionGeneratorField = requireDeclaredField(this.lodSessionClass, "generator");
        this.sessionFastPathField = findDeclaredField(this.lodSessionClass, "fastPathCheck");
        this.sessionBiomesField = findDeclaredField(this.lodSessionClass, "biomes");
        this.sessionGenLevelMethod = requireDeclaredMethod(this.lodSessionClass, "genLevel");
        this.sessionRemakeAllTilesMethod = findMethodOrNull(this.lodSessionClass, "remakeAllTiles");

        this.terrainSourceInterface = this.sessionGeneratorField.getType();
        if (!this.terrainSourceInterface.isInterface()) {
            throw new IllegalStateException("Expected SGVK TerrainSource to be an interface, got " + this.terrainSourceInterface.getName());
        }

        Method generateMethod = findGenerateMethod(this.terrainSourceInterface);
        Class<?>[] genParams = generateMethod.getParameterTypes();
        this.columnBufferClass = genParams[0];
        this.blockVisualCatalogClass = genParams[1];
        this.biomeTintPaletteClass = genParams[2];

        // ColumnBuffer fields (minY/maxY + 4 public non-static tile coordinate int fields)
        this.colMinY = requirePublicField(this.columnBufferClass, "minY");
        this.colMaxY = requirePublicField(this.columnBufferClass, "maxY");
        this.colOriginX = resolvePublicIntField(this.columnBufferClass, 0, "originX");
        this.colOriginZ = resolvePublicIntField(this.columnBufferClass, 1, "originZ");
        this.colLodLevel = resolvePublicIntField(this.columnBufferClass, 2, "lodLevel");
        this.colStride = resolvePublicIntField(this.columnBufferClass, 3, "stride");

        Method isLockedM = resolveUniqueMethod(this.columnBufferClass, boolean.class, int.class);
        this.colIsLocked = lookup.unreflect(isLockedM);

        // Distinguish unlocked appendSpan(col, yBot, yTop, model, biome, light) dynamically via lock(0) probe
        Method appendSpanM = resolveUnlockedAppendSpan(this.columnBufferClass, this.colMinY, this.colMaxY);
        this.colAppendSpan = lookup.unreflect(appendSpanM);

        Method resetM = resolveUniqueMethodOrNull(this.columnBufferClass, void.class, long.class, int.class, int.class);
        this.colReset = resetM != null ? lookup.unreflect(resetM) : null;

        Method finishM = this.columnBufferClass.getMethod("finish");
        this.colFinish = lookup.unreflect(finishM);

        // BlockIds interface (idFor(BlockState))
        Class<?> blockIds = findBlockIdsInterface(this.blockVisualCatalogClass);
        this.blockIdsInterface = blockIds != null ? blockIds : this.blockVisualCatalogClass;
        Method idForM = this.blockIdsInterface.getMethod("idFor", BlockState.class);
        this.blockIdFor = lookup.unreflect(idForM);

        // BiomeTintPalette
        this.tintSourceField = findPublicField(this.biomeTintPaletteClass, "source");
        this.tintApiInterface = this.tintSourceField != null ? this.tintSourceField.getType() : null;

        Method baseSlotM = resolveUniqueMethod(this.biomeTintPaletteClass, int.class, Holder.class);
        this.biomeBaseSlot = lookup.unreflect(baseSlotM);

        Method[] tintSlots = resolveBiomeTintSlotMethods(this.biomeTintPaletteClass);
        this.biomePlaceSlot = lookup.unreflect(tintSlots[0]);
        this.biomeDirectSlot = tintSlots[1] != null ? lookup.unreflect(tintSlots[1]) : null;
    }

    public static SgvkReflect get() {
        if (!defaultProbed) {
            synchronized (SgvkReflect.class) {
                if (!defaultProbed) {
                    try {
                        cachedDefault = discover(SgvkReflect.class.getClassLoader());
                    } catch (Throwable t) {
                        Stratafront.LOGGER.warn("[StrataFront SGVK] Reflection probe failed: {}", t.toString());
                        cachedDefault = null;
                    } finally {
                        defaultProbed = true;
                    }
                }
            }
        }
        return cachedDefault;
    }

    /**
     * Discovers SGVK bindings from an arbitrary {@link ClassLoader}.
     */
    public static SgvkReflect discover(ClassLoader loader) throws ReflectiveOperationException {
        return new SgvkReflect(loader);
    }

    public Object currentSession() {
        try {
            return this.sessionGetter.invoke();
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public Collection<Object> sideSessions() {
        if (this.sideSessionsGetter == null) {
            return java.util.List.of();
        }
        try {
            Object res = this.sideSessionsGetter.invoke();
            return res instanceof Collection<?> c ? (Collection<Object>) c : java.util.List.of();
        } catch (Throwable t) {
            return java.util.List.of();
        }
    }

    public boolean isCavesEnabled() {
        if (this.configGetter == null || this.configCavesField == null) {
            return false;
        }
        try {
            Object cfg = this.configGetter.invoke();
            return cfg != null && this.configCavesField.getBoolean(cfg);
        } catch (Throwable t) {
            return false;
        }
    }

    public ServerLevel getSessionServerLevel(Object session) {
        if (session == null) {
            return null;
        }
        try {
            Object level = this.sessionGenLevelMethod.invoke(session);
            return level instanceof ServerLevel sl ? sl : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public Object getSessionGenerator(Object session) {
        try {
            return this.sessionGeneratorField.get(session);
        } catch (Throwable t) {
            return null;
        }
    }

    public void setSessionGenerator(Object session, Object generatorProxy) throws IllegalAccessException {
        this.sessionGeneratorField.set(session, generatorProxy);
    }

    public void interruptSurfaceLearner(Object session) {
        if (this.sessionFastPathField == null || session == null) {
            return;
        }
        try {
            Object thread = this.sessionFastPathField.get(session);
            if (thread instanceof Thread t && t.isAlive()) {
                t.interrupt();
            }
        } catch (Throwable ignored) {
        }
    }

    public void remakeAllTiles(Object session) {
        if (this.sessionRemakeAllTilesMethod == null || session == null) {
            return;
        }
        try {
            this.sessionRemakeAllTilesMethod.invoke(session);
        } catch (Throwable t) {
            Stratafront.LOGGER.debug("[StrataFront SGVK] remakeAllTiles call failed: {}", t.toString());
        }
    }

    public Object newTerrainSourceProxy(InvocationHandler handler) {
        return Proxy.newProxyInstance(
            this.terrainSourceInterface.getClassLoader(),
            new Class<?>[]{this.terrainSourceInterface},
            handler
        );
    }

    public TileGeometry readTileGeometry(Object columnBuffer) {
        try {
            int originX = this.colOriginX.getInt(columnBuffer);
            int originZ = this.colOriginZ.getInt(columnBuffer);
            int lodLevel = this.colLodLevel.getInt(columnBuffer);
            int stride = this.colStride.getInt(columnBuffer);
            int minY = this.colMinY.getInt(columnBuffer);
            int maxY = this.colMaxY.getInt(columnBuffer);
            return new TileGeometry(originX, originZ, lodLevel, Math.max(1, stride), minY, maxY);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to read SGVK ColumnBuffer fields", e);
        }
    }

    public record TileGeometry(int originX, int originZ, int lodLevel, int stride, int minY, int maxY) {
    }

    /**
     * Abstract column sink consumed by {@link StrataSgvkTileBuilder}. Backed by {@link LiveColumnSink}
     * at runtime and by lightweight mock sinks in unit tests.
     */
    public interface ColumnSink {
        boolean isLocked(int col);

        int idFor(BlockState state);

        int biomeBaseSlot(Holder<Biome> biome);

        int biomeSlotAt(Holder<Biome> biome, int baseSlot, int blockX, int blockZ);

        int biomeDirectSlot(Holder<Biome> biome, int grassRgb, int foliageRgb, int waterRgb);

        void appendSpan(int col, int yBottom, int yTopExclusive, int modelId, int biomeIdx, int lightByte);
    }

    /**
     * Thread-local cached live adapter around an SGVK {@code (ColumnBuffer, BlockIds, BiomeTintPalette)} triple.
     */
    public static final class LiveColumnSink implements ColumnSink {
        private final SgvkReflect reflect;
        private Object buffer;
        private Object blockIds;
        private Object tintPalette;
        private Object cachedBlockIdsRef;
        private final IdentityHashMap<BlockState, Integer> modelIdCache = new IdentityHashMap<>(512);
        private Object cachedPaletteRef;
        private final IdentityHashMap<Holder<Biome>, Integer> biomeSlotCache = new IdentityHashMap<>(64);
        private static final int DIRECT_CACHE_SIZE = 64;
        private static final int DIRECT_CACHE_MASK = DIRECT_CACHE_SIZE - 1;
        private final Holder<?>[] directBiome = new Holder<?>[DIRECT_CACHE_SIZE];
        private final int[] directGrass = new int[DIRECT_CACHE_SIZE];
        private final int[] directFoliage = new int[DIRECT_CACHE_SIZE];
        private final int[] directWater = new int[DIRECT_CACHE_SIZE];
        private final int[] directSlot = new int[DIRECT_CACHE_SIZE];

        public LiveColumnSink(SgvkReflect reflect) {
            this.reflect = reflect;
            java.util.Arrays.fill(this.directSlot, -1);
        }

        public void bind(Object columnBuffer, Object blockIds, Object biomeTintPalette) {
            this.buffer = columnBuffer;
            this.blockIds = blockIds;
            this.tintPalette = biomeTintPalette;
            if (this.cachedBlockIdsRef != blockIds) {
                this.cachedBlockIdsRef = blockIds;
                this.modelIdCache.clear();
            }
            if (this.cachedPaletteRef != biomeTintPalette) {
                this.cachedPaletteRef = biomeTintPalette;
                this.biomeSlotCache.clear();
                java.util.Arrays.fill(this.directSlot, -1);
                java.util.Arrays.fill(this.directBiome, null);
            }
        }

        public void unbind() {
            this.buffer = null;
            this.blockIds = null;
            this.tintPalette = null;
        }

        public void clearAllCaches() {
            this.buffer = null;
            this.blockIds = null;
            this.tintPalette = null;
            this.cachedBlockIdsRef = null;
            this.cachedPaletteRef = null;
            this.modelIdCache.clear();
            this.biomeSlotCache.clear();
            java.util.Arrays.fill(this.directSlot, -1);
            java.util.Arrays.fill(this.directBiome, null);
        }

        @Override
        public boolean isLocked(int col) {
            try {
                return (boolean) this.reflect.colIsLocked.invoke(this.buffer, col);
            } catch (Throwable t) {
                throw new RuntimeException("SGVK ColumnBuffer.isLocked failed", t);
            }
        }

        @Override
        public int idFor(BlockState state) {
            if (state == null || state.isAir()) {
                return 0;
            }
            Integer cached = this.modelIdCache.get(state);
            if (cached != null) {
                return cached;
            }
            try {
                int id = (int) this.reflect.blockIdFor.invoke(this.blockIds, state);
                if (this.modelIdCache.size() < 4096) {
                    this.modelIdCache.put(state, id);
                }
                return id;
            } catch (Throwable t) {
                throw new RuntimeException("SGVK BlockIds.idFor failed for " + state, t);
            }
        }

        @Override
        public int biomeBaseSlot(Holder<Biome> biome) {
            if (biome == null) {
                return 0;
            }
            Integer cached = this.biomeSlotCache.get(biome);
            if (cached != null) {
                return cached;
            }
            try {
                int slot = (int) this.reflect.biomeBaseSlot.invoke(this.tintPalette, biome);
                if (this.biomeSlotCache.size() < 256) {
                    this.biomeSlotCache.put(biome, slot);
                }
                return slot;
            } catch (Throwable t) {
                return 0;
            }
        }

        @Override
        public int biomeSlotAt(Holder<Biome> biome, int baseSlot, int blockX, int blockZ) {
            if (biome == null) {
                return baseSlot;
            }
            try {
                return (int) this.reflect.biomePlaceSlot.invoke(this.tintPalette, biome, baseSlot, blockX, blockZ);
            } catch (Throwable t) {
                return baseSlot;
            }
        }

        @Override
        public int biomeDirectSlot(Holder<Biome> biome, int grassRgb, int foliageRgb, int waterRgb) {
            if (biome == null || this.reflect.biomeDirectSlot == null) {
                return biomeBaseSlot(biome);
            }
            int idx = (((System.identityHashCode(biome) * 31 ^ grassRgb) * 31 ^ foliageRgb) * 31 ^ waterRgb);
            idx = (idx ^ (idx >>> 16)) & DIRECT_CACHE_MASK;
            int cached = this.directSlot[idx];
            if (cached >= 0
                && this.directBiome[idx] == biome
                && this.directGrass[idx] == grassRgb
                && this.directFoliage[idx] == foliageRgb
                && this.directWater[idx] == waterRgb) {
                return cached;
            }
            try {
                int slot = (int) this.reflect.biomeDirectSlot.invoke(this.tintPalette, biome, grassRgb, foliageRgb, waterRgb);
                this.directBiome[idx] = biome;
                this.directGrass[idx] = grassRgb;
                this.directFoliage[idx] = foliageRgb;
                this.directWater[idx] = waterRgb;
                this.directSlot[idx] = slot;
                return slot;
            } catch (Throwable t) {
                return biomeBaseSlot(biome);
            }
        }

        @Override
        public void appendSpan(int col, int yBottom, int yTopExclusive, int modelId, int biomeIdx, int lightByte) {
            if (modelId == 0 || yTopExclusive <= yBottom) {
                return;
            }
            try {
                this.reflect.colAppendSpan.invoke(this.buffer, col, yBottom, yTopExclusive, modelId, biomeIdx, lightByte);
            } catch (Throwable t) {
                throw new RuntimeException("SGVK ColumnBuffer.appendSpan failed", t);
            }
        }
    }

    public String describeBindings() {
        return "LodSession=" + this.lodSessionClass.getSimpleName()
            + ", TerrainSource=" + this.terrainSourceInterface.getSimpleName()
            + ", ColumnBuffer=" + this.columnBufferClass.getSimpleName()
            + ", BlockIds=" + this.blockIdsInterface.getSimpleName()
            + ", BiomeTintPalette=" + this.biomeTintPaletteClass.getSimpleName()
            + ", CavesConfig=" + (this.configGetter != null && this.configCavesField != null ? "bound" : "default(false)");
    }

    // --- Reflection resolution helpers ---

    private static Method findGenerateMethod(Class<?> terrainSourceIface) throws NoSuchMethodException {
        for (Method m : terrainSourceIface.getMethods()) {
            if ("generate".equals(m.getName()) && m.getParameterCount() == 3 && m.getReturnType() == boolean.class) {
                return m;
            }
        }
        throw new NoSuchMethodException("No generate(3) method on " + terrainSourceIface.getName());
    }

    private static Class<?> findBlockIdsInterface(Class<?> visualCatalogClass) {
        for (Class<?> iface : visualCatalogClass.getInterfaces()) {
            for (Method m : iface.getMethods()) {
                if ("idFor".equals(m.getName()) && m.getParameterCount() == 1 && m.getParameterTypes()[0] == BlockState.class) {
                    return iface;
                }
            }
        }
        return null;
    }

    private static Field requireDeclaredField(Class<?> owner, String name) throws NoSuchFieldException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Field findDeclaredField(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static Field requirePublicField(Class<?> owner, String name) throws NoSuchFieldException {
        Field f = owner.getField(name);
        f.setAccessible(true);
        return f;
    }

    private static Field findPublicField(Class<?> owner, String name) {
        try {
            Field f = owner.getField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static Field resolvePublicIntField(Class<?> owner, int orderIndex, String label)
        throws NoSuchFieldException {
        int idx = 0;
        for (Field cand : owner.getDeclaredFields()) {
            int mods = cand.getModifiers();
            if (Modifier.isPublic(mods) && !Modifier.isStatic(mods) && cand.getType() == int.class) {
                String n = cand.getName();
                if (!"minY".equals(n) && !"maxY".equals(n)) {
                    if (idx == orderIndex) {
                        cand.setAccessible(true);
                        return cand;
                    }
                    idx++;
                }
            }
        }
        throw new NoSuchFieldException("Cannot resolve int field " + label + " on " + owner.getName());
    }

    private static Method requireDeclaredMethod(Class<?> owner, String name, Class<?>... params) throws NoSuchMethodException {
        Method m = owner.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    private static Method findMethodOrNull(Class<?> owner, String name, Class<?>... params) {
        try {
            Method m = owner.getMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Method resolveUniqueMethod(Class<?> owner, Class<?> returnType, Class<?>... params)
        throws NoSuchMethodException {
        Method m = resolveUniqueMethodOrNull(owner, returnType, params);
        if (m == null) {
            throw new NoSuchMethodException("Cannot uniquely resolve method on " + owner.getName());
        }
        return m;
    }

    private static Method resolveUniqueMethodOrNull(Class<?> owner, Class<?> returnType, Class<?>... params) {
        Method matched = null;
        for (Method cand : owner.getMethods()) {
            if (!Modifier.isStatic(cand.getModifiers())
                && cand.getReturnType() == returnType
                && java.util.Arrays.equals(cand.getParameterTypes(), params)) {
                if (matched != null) {
                    return null;
                }
                matched = cand;
            }
        }
        if (matched != null) {
            matched.setAccessible(true);
        }
        return matched;
    }

    private static Method resolveUnlockedAppendSpan(
        Class<?> colBufClass, Field minYField, Field maxYField
    ) throws ReflectiveOperationException {
        java.util.List<Method> candidates = new java.util.ArrayList<>();
        Class<?>[] sig = {int.class, int.class, int.class, int.class, int.class, int.class};
        for (Method cand : colBufClass.getDeclaredMethods()) {
            int mods = cand.getModifiers();
            if (Modifier.isPublic(mods) && !Modifier.isStatic(mods)
                && cand.getReturnType() == void.class
                && java.util.Arrays.equals(cand.getParameterTypes(), sig)) {
                cand.setAccessible(true);
                candidates.add(cand);
            }
        }
        if (candidates.isEmpty()) {
            throw new NoSuchMethodException("No (IIIIII)V appendSpan method on " + colBufClass.getName());
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        // Probe on a temporary ColumnBuffer: unlocked write skips locked col 0, writes unlocked col 1
        Field countField = findDeclaredField(colBufClass, "count");
        Method lockM = findMethodOrNull(colBufClass, "lock", int.class);
        if (countField != null && lockM != null) {
            for (Method cand : candidates) {
                Object probe = colBufClass.getDeclaredConstructor().newInstance();
                minYField.setInt(probe, -64);
                maxYField.setInt(probe, 64);
                lockM.invoke(probe, 0);
                cand.invoke(probe, 0, 0, 1, 1, 0, 15);
                int afterLocked = countField.getInt(probe);
                cand.invoke(probe, 1, 0, 1, 1, 0, 15);
                int afterUnlocked = countField.getInt(probe);
                if (afterLocked == 0 && afterUnlocked > 0) {
                    return cand;
                }
            }
        }
        return candidates.get(0);
    }

    private static Method[] resolveBiomeTintSlotMethods(Class<?> paletteClass) throws ReflectiveOperationException {
        java.util.List<Method> candidates = new java.util.ArrayList<>();
        Class<?>[] sig = {Holder.class, int.class, int.class, int.class};
        for (Method cand : paletteClass.getDeclaredMethods()) {
            int mods = cand.getModifiers();
            if (Modifier.isPublic(mods) && !Modifier.isStatic(mods)
                && cand.getReturnType() == int.class
                && java.util.Arrays.equals(cand.getParameterTypes(), sig)) {
                cand.setAccessible(true);
                candidates.add(cand);
            }
        }
        if (candidates.isEmpty()) {
            throw new NoSuchMethodException("No (Holder,int,int,int)I tint slot method on " + paletteClass.getName());
        }
        if (candidates.size() == 1) {
            return new Method[]{candidates.get(0), null};
        }
        // Probe on a temporary BiomeTintPalette: placeSlot(null, baseSlot=42, 0, 0) returns 42 unchanged,
        // whereas directSlot(null, grassRgb, foliageRgb, waterRgb) packs RGB into a low palette index (!= 42).
        Method placeSlot = null;
        Method directSlot = null;
        try {
            Object probe = paletteClass.getDeclaredConstructor().newInstance();
            for (Method cand : candidates) {
                try {
                    int res = (int) cand.invoke(probe, null, 42, 0, 0);
                    if (res == 42 && placeSlot == null) {
                        placeSlot = cand;
                    } else if (directSlot == null) {
                        directSlot = cand;
                    }
                } catch (Throwable ignored) {
                    if (directSlot == null) {
                        directSlot = cand;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (placeSlot == null) {
            placeSlot = candidates.get(0);
            directSlot = candidates.size() > 1 ? candidates.get(1) : null;
        }
        return new Method[]{placeSlot, directSlot};
    }
}
