package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntBinaryOperator;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/**
 * Modular multi-process geological cave engine orchestrating independent {@link CaveFeature} modules:
 * karst galleries, mountain rift-caverns, glacial ice cathedrals, breakdown domes, vadose shafts,
 * finite tectonic faults, volcanic lava tubes, coastal sea caves, and mantle magma caverns.
 */
public final class TectonicCaveGenerator {
    public static final int SOLID = 0;
    public static final int AIR = 1, LAVA = 2, PILLAR = 3, CRUST = 4, WATER = 5, SPELEOTHEM = 6,
        TUBE_WALL = 7, MANTLE_CRUST = 8, GLACIAL_CRUST = 9, GLACIAL_PILLAR = 10;

    public static final byte KIND_KARST = 0;
    public static final byte KIND_LAVA_TUBE = 1;
    public static final byte KIND_MANTLE = 2;
    public static final byte KIND_MOUNTAIN_RIFT = 3;
    public static final byte KIND_CHAMBER = 4;
    public static final byte KIND_GLACIAL = 5;

    private static final Column EMPTY = new Column(new Interval[0], null, 0, 0f, 0, false, 0, 0);
    public static final Column EMPTY_COLUMN = EMPTY;

    private final CaveContext ctx;
    private final SeaCaveFeature seaCaves;

    List<SeaCaveFeature.Site> seaCavesIn(int x, int z, int endX, int endZ) {
        return seaCaves.sitesIn(x, z, endX, endZ);
    }
    private final double caveRiverProtection;
    private final MountainRiftFeature mountainRifts;
    private final GlacialCavernFeature glacialCaverns;
    private final BreakdownChamberFeature chambers;
    private final int chamberFeatureIndex;
    private final TectonicFaultFeature tectonicFaults;
    private final MantleCavernFeature mantleCaverns;
    private final int mantleFeatureIndex;
    private final CaveFeature[] activeFeatures;

    public TectonicCaveGenerator(long seed, WorldBounds bounds, CaveSettings settings) {
        this(seed, bounds, TerrainSettings.defaults().withCaves(settings), null);
    }

    public TectonicCaveGenerator(long seed, WorldBounds bounds, TerrainSettings world) {
        this(seed, bounds, world, null);
    }

    public TectonicCaveGenerator(long seed, WorldBounds bounds, TerrainSettings world, IntBinaryOperator surfaceHeightSampler) {
        this(seed, bounds, world, surfaceHeightSampler, null);
    }

    TectonicCaveGenerator(long seed, WorldBounds bounds, TerrainSettings world,
                          IntBinaryOperator surfaceHeightSampler, TerrainEngine terrain) {
        this.ctx = new CaveContext(seed, bounds, world, surfaceHeightSampler);
        this.caveRiverProtection = clamp(world.option(CAVE_RIVER_PROTECTION), 0, 4);

        KarstGalleryFeature karst = new KarstGalleryFeature(ctx, world);
        ClassicCavernFeature classicCaverns = new ClassicCavernFeature(ctx, world);
        this.mountainRifts = new MountainRiftFeature(ctx, world);
        this.glacialCaverns = new GlacialCavernFeature(ctx, world);
        this.chambers = new BreakdownChamberFeature(ctx, world);
        VadoseShaftFeature shafts = new VadoseShaftFeature(ctx, world);
        this.tectonicFaults = new TectonicFaultFeature(ctx, world);
        LavaTubeFeature lavaTubes = new LavaTubeFeature(ctx, world);
        seaCaves = new SeaCaveFeature(ctx, world, terrain);
        this.mantleCaverns = new MantleCavernFeature(ctx, world);

        List<CaveFeature> enabled = new ArrayList<>(10);
        if (karst.enabled()) enabled.add(karst);
        if (classicCaverns.enabled()) enabled.add(classicCaverns);
        if (mountainRifts.enabled()) enabled.add(mountainRifts);
        if (glacialCaverns.enabled()) enabled.add(glacialCaverns);
        int chamberIdx = -1;
        if (chambers.enabled()) {
            chamberIdx = enabled.size();
            enabled.add(chambers);
        }
        this.chamberFeatureIndex = chamberIdx;
        if (shafts.enabled()) enabled.add(shafts);
        if (tectonicFaults.enabled()) enabled.add(tectonicFaults);
        if (lavaTubes.enabled()) enabled.add(lavaTubes);
        if (seaCaves.enabled()) enabled.add(seaCaves);
        int mantleIdx = -1;
        if (mantleCaverns.enabled()) {
            mantleIdx = enabled.size();
            enabled.add(mantleCaverns);
        }
        this.mantleFeatureIndex = mantleIdx;
        this.activeFeatures = enabled.toArray(CaveFeature[]::new);
    }

    public int mantleTopY() {
        return mantleCaverns.topY();
    }

    double mountainPortalScale() {
        return mountainRifts.portalScale;
    }

    double glacialPortalScale() {
        return glacialCaverns.portalScale;
    }

    int mountainMinY() {
        return mountainRifts.minY;
    }

    int mountainMaxY() {
        return mountainRifts.maxY;
    }

    int glacialMinY() {
        return glacialCaverns.minY;
    }

    int glacialMaxY() {
        return glacialCaverns.maxY;
    }

    int riverProtectionShell(TerrainEngine.UndergroundRiver river) {
        if (caveRiverProtection <= 0.01) return 0;
        int vaultH = Math.max(2, river.ceiling() - river.bed());
        int waterDepth = Math.max(1, river.water() - river.bed());
        int sizePad = (int) Math.round(Math.min(10, vaultH * 0.35 + waterDepth * 0.25));
        return Math.max(1, (int) Math.round((ctx.settings.waterBuffer() + sizePad) * caveRiverProtection));
    }

    public ChunkCaves prepareChunk(int minX, int minZ, int maxX, int maxZ) {
        if (!ctx.settings.enabled() || activeFeatures.length == 0) return ChunkCaves.EMPTY;
        Object[] slices = new Object[activeFeatures.length];
        for (int i = 0; i < activeFeatures.length; i++) {
            slices[i] = activeFeatures[i].prepareChunk(minX, minZ, maxX, maxZ);
        }
        return new ChunkCaves(slices);
    }

    public Column sample(int x, int z, TerrainEngine.Column surface) {
        return sample(x, z, surface, null);
    }

    public Column sample(int x, int z, TerrainEngine.Column surface, ChunkCaves prepared) {
        if (!ctx.settings.enabled()) return EMPTY;
        int bottom = ctx.bounds.minY() + 8;
        int ceiling = Math.min(ctx.bounds.maxY() - 2, surface.height() - ctx.settings.cover());
        if (surface.waterLevel() > surface.height()) {
            int waterDepth = surface.waterLevel() - surface.height();
            int surfacePad = (int) Math.round((ctx.settings.waterBuffer() + Math.min(8, waterDepth * 0.25))
                * Math.max(0.5, Math.min(2.0, caveRiverProtection)));
            ceiling = Math.min(ceiling, surface.height() - surfacePad - 1);
        }
        if (ceiling < bottom) return EMPTY;

        var megacavern = ctx.settings.megacaverns();
        int lava = ctx.bounds.minY() + megacavern.lavaOffset();
        int deepCeiling = Math.min(ceiling, surface.height() - megacavern.cover());
        double wallRough = simplex(ctx.seed + 103, x, z, 21) * 0.65 + simplex(ctx.seed + 104, x, z, 8.0) * 0.35;
        Interval chamber = ctx.deep ? chamber(x, z, bottom, deepCeiling, wallRough) : null;

        List<Interval> voids = new ArrayList<>(6);
        double dry = 1 - smooth(ctx.settings.zones().dryThreshold() - 0.14, ctx.settings.zones().dryThreshold() + 0.14,
            surface.humidity());
        double dryScale = ctx.settings.zones().enabled() ? 1 - 0.17 * dry * ctx.settings.zones().weights().dry() : 1;

        var waves = ctx.settings.waves();
        double warpWave = Math.max(95, ctx.settings.faultSpacing() * 0.55 / waves.frequency());
        double warpAmp = 24 * waves.amplitude();
        double wx = x + warpAmp * simplex(ctx.seed + 101, x, z, warpWave);
        double wz = z + warpAmp * simplex(ctx.seed + 102, x, z, warpWave);

        Object[] slices = prepared != null ? prepared.slices : null;
        for (int i = 0; i < activeFeatures.length; i++) {
            Object slice = slices != null && i < slices.length ? slices[i] : null;
            activeFeatures[i].sample(voids, x, z, wx, wz, surface, bottom, ceiling, dryScale, wallRough, slice);
        }

        // Seal deep lava vaults (mantle magma chambers & lava-bearing breakdown vaults) inside a solid
        // 3D rock shell so the unified cave network and deep megacaverns never open directly into them.
        Object mantleSlice = mantleFeatureIndex >= 0 && slices != null && mantleFeatureIndex < slices.length
            ? slices[mantleFeatureIndex] : null;
        Object chamberSlice = chamberFeatureIndex >= 0 && slices != null && chamberFeatureIndex < slices.length
            ? slices[chamberFeatureIndex] : null;
        boolean inMantleHalo = mantleCaverns.inVaultHalo(x, z, wallRough, mantleSlice);
        int mantleSealTop = mantleCaverns.topY() + MantleCavernFeature.VAULT_SHELL;
        voids = sealLavaVaults(voids, inMantleHalo, mantleCaverns.topY());
        voids = chambers.sealLavaHalos(voids, x, z, surface.height(), bottom, wallRough, chamberSlice);
        if (inMantleHalo && chamber != null && chamber.bottom <= mantleSealTop) {
            chamber = chamber.top > mantleSealTop + 3 ? new Interval(mantleSealTop + 1, chamber.top) : null;
        }
        chamber = chambers.trimMegacavern(chamber, x, z, surface.height(), bottom, wallRough, chamberSlice);

        // Protect ONLY the underground river's own vertical rock sleeve (scaled by river size & CAVE_RIVER_PROTECTION).
        var river = surface.underground();
        if (river.present()) {
            int shell = riverProtectionShell(river);
            if (shell > 0) {
                int protectMin = river.bed() - shell;
                int protectMax = river.ceiling() + shell;
                voids = excludeBand(voids, protectMin, protectMax);
                if (chamber != null && chamber.bottom <= protectMax && chamber.top >= protectMin) {
                    if (chamber.bottom < protectMin - 3) {
                        chamber = new Interval(chamber.bottom, protectMin - 1);
                    } else if (chamber.top > protectMax + 3) {
                        chamber = new Interval(protectMax + 1, chamber.top);
                    } else {
                        chamber = null;
                    }
                }
            }
        }

        if (voids.size() > 1) {
            voids.sort(Comparator.comparingInt(Interval::bottom));
        }
        chamber = protectFluidBasins(voids, chamber, wallRough);
        if (voids.size() > 1) {
            voids.sort(Comparator.comparingInt(Interval::bottom));
        }
        boolean wetChamber = chamber != null && chamber.bottom <= lava && chamber.top >= lava + 4;
        float chamberPillarCore = 0f;
        int chamberPillarSalt = 0;
        if (chamber != null) {
            long packed = chamberPillar(x, z);
            chamberPillarCore = Float.intBitsToFloat((int) (packed >>> 32));
            chamberPillarSalt = (int) packed;
        }
        return new Column(join(voids), chamber, lava, chamberPillarCore, chamberPillarSalt, wetChamber, x, z);
    }

    List<MountainRift> mountainRiftsIn(int minX, int minZ, int maxX, int maxZ) {
        return mountainRifts.riftsIn(minX, minZ, maxX, maxZ);
    }

    void clearCaches() {
        ctx.clearCaches();
        if (seaCaves != null) {
            seaCaves.clearCaches();
        }
    }

    List<GlacialCavern> glacialCavernsIn(int minX, int minZ, int maxX, int maxZ) {
        return glacialCaverns.cavernsIn(minX, minZ, maxX, maxZ);
    }

    boolean nearMountainRift(int x, int z) {
        return mountainRifts.nearRift(x, z);
    }

    boolean nearGlacialCavern(int x, int z) {
        return glacialCaverns.nearGlacial(x, z);
    }

    int mountainRiftBaseFloor(MountainRift rift, double aboveSea, int effMin, int effMax, double cathedralH) {
        return mountainRifts.baseFloor(rift, aboveSea, effMin, effMax, cathedralH);
    }

    int glacialBaseFloor(GlacialCavern g, double aboveSea, int effMin, int effMax, double domeH) {
        return glacialCaverns.baseFloor(g, aboveSea, effMin, effMax, domeH);
    }

    Field field(double x, double z) {
        return tectonicFaults.field(x, z);
    }

    private Interval chamber(int x, int z, int bottom, int ceiling, double wallRough) {
        var config = ctx.settings.megacaverns();
        double scale = config.scale();
        double basin = noise(ctx.seed + 61, x, z, scale) + 0.23 * simplex(ctx.seed + 62, x, z, scale * 0.47);
        double dome = smoother(0.16, 0.68, basin);
        if (dome <= 0) return null;
        double floor = bottom + 7 + 7 * noise(ctx.seed + 63, x, z, scale * 0.61) + 1.4 * wallRough;
        double middle = floor + config.height() * 0.43;
        int low = Math.max(bottom, (int) Math.ceil(lerp(middle, floor, dome)));
        int high = Math.min(ceiling, (int) Math.floor(middle + config.height() * 0.62 * dome + 2.8 * wallRough));
        return high - low >= 3 ? new Interval(low, high) : null;
    }

    private long chamberPillar(int x, int z) {
        int size = 72;
        int gx = Math.floorDiv(x, size), gz = Math.floorDiv(z, size);
        long bits = hash(ctx.seed + 73, gx, gz);
        if (unit(bits) >= ctx.settings.megacaverns().pillarChance()) return 0L;
        double dx = Math.floorMod(x, size) - (size * (0.31 + 0.38 * unit(mix(bits + 1))));
        double dz = Math.floorMod(z, size) - (size * (0.31 + 0.38 * unit(mix(bits + 2))));
        double radius = 4 + 8 * unit(mix(bits + 3));
        float core = pillarCore(dx * dx + dz * dz, radius);
        if (core <= 0f) return 0L;
        int salt = (int) (bits ^ (bits >>> 32));
        return (((long) Float.floatToRawIntBits(core)) << 32) | (salt & 0xffffffffL);
    }

    static float pillarCore(double distSq, double radius) {
        double outer = radius * 1.48;
        if (distSq >= outer * outer) return 0f;
        double d = Math.sqrt(distSq) / outer;
        return (float) Math.max(0.01, 1.0 - d);
    }

    /**
     * 3D organic pillar sculpting: flared floor/ceiling attachments, warped rough ribs,
     * waist taper, deep oblique fractures, and broken/split stalactite+stalagmite halves.
     */
    static boolean pillarSolidAt(int x, int y, int z, int bottom, int top, float core, int salt) {
        if (core <= 0f) return false;
        int h = top - bottom;
        if (h < 3) return core >= 0.38f;
        double t = (y - bottom) / (double) h;
        double endDist = Math.min(t, 1.0 - t);
        // Flared roots/capitals where the column attaches to floor and ceiling + slender waist in the middle.
        double flare = Math.pow(Math.max(0.0, 1.0 - endDist / 0.28), 1.8) * 0.44;
        double waist = -0.08 * Math.sin(t * Math.PI);

        // Warped 3D torsion, sedimentary ridges, and block-level surface roughness.
        double warp = simplex(salt, x + y * 0.42, z - y * 0.38, 6.0) * 0.22;
        double strata = Math.sin(y * 0.55 + (salt & 15)) * 0.085
            + Math.sin(y * 1.25 + ((salt >>> 4) & 15)) * 0.05;
        long fine = mix(((long) salt) ^ x * 0x9e3779b97f4a7c15L ^ y * 0xbf58476d1ce4e5b9L ^ z * 0x94d049bb133111ebL);
        double rough = (unit(fine) - 0.5) * 0.22;

        // Cracks, oblique notches, and split/broken columns on tall spans (never break right at floor/ceiling).
        double fracture = 0.0;
        if (h >= 11 && endDist > 0.14) {
            int style = (int) (mix(salt) & 7);
            double breakT = 0.34 + 0.32 * unit(mix(salt + 3L));
            double slant = (((x + (salt & 7)) & 7) - 3.5) * 0.018
                + (((z + ((salt >>> 3) & 7)) & 7) - 3.5) * 0.018;
            double distToBreak = Math.abs(t - (breakT + slant));
            if (style == 0 || style == 1) {
                // Split / broken column: clean jagged gap in the middle, tapered broken stubs above & below.
                double gapHalf = Math.max(2.2 / h, 0.09 + 0.06 * unit(mix(salt + 5L)));
                if (distToBreak < gapHalf) return false;
                double taperZone = gapHalf + 0.16;
                if (distToBreak < taperZone) {
                    double u = 1.0 - (distToBreak - gapHalf) / (taperZone - gapHalf);
                    fracture = -0.58 * u * u;
                }
            } else if (style == 2 || style == 3) {
                // Deep oblique crack / chunk chipped out of one side of the column.
                double side = simplex(salt + 9L, x + y * 0.18, z - y * 0.18, 8.5);
                if (distToBreak < 0.17 && side > -0.15) {
                    double u = 1.0 - distToBreak / 0.17;
                    fracture = -0.52 * u * (0.45 + 0.55 * Math.min(1.0, (side + 0.15) / 0.75));
                }
            }
        }
        // Tame per-voxel noise near cracks/breaks so broken tips stay chunky without single floating specks.
        if (fracture < -0.05) {
            rough *= 0.32;
        }

        double effective = core + flare + waist + warp + strata + rough + fracture;
        return effective >= 0.44;
    }

    private static List<Interval> sealLavaVaults(List<Interval> voids, boolean inMantleHalo, int mantleTopY) {
        if (voids.isEmpty()) return voids;
        int shell = MantleCavernFeature.VAULT_SHELL;
        boolean hasVault = inMantleHalo;
        if (!hasVault) {
            for (int i = 0; i < voids.size(); i++) {
                Interval iv = voids.get(i);
                if (isSealedLavaVault(iv)) {
                    hasVault = true;
                    break;
                }
            }
        }
        if (!hasVault) return voids;

        List<Interval> result = new ArrayList<>(voids.size());
        for (int i = 0; i < voids.size(); i++) {
            Interval iv = voids.get(i);
            if (iv.kind == KIND_MANTLE) {
                result.add(iv);
                continue;
            }
            boolean isLavaChamber = iv.lava != TerrainEngine.NO_WATER && iv.kind == KIND_CHAMBER;
            int bot = iv.bottom;
            int top = iv.top;
            // Hermetically seal mantle magma vaults (horizontal halo + vertical rock shell)
            // against EVERY non-mantle cave type, including lava tubes and breakdown chambers.
            if (inMantleHalo && bot <= mantleTopY + shell) {
                bot = mantleTopY + shell + 1;
            }
            if (top - bot < 3) continue;
            if (isLavaChamber) {
                int lava = iv.lava >= bot && iv.lava <= top - 3 ? iv.lava : TerrainEngine.NO_WATER;
                int water = lava == TerrainEngine.NO_WATER && iv.water != TerrainEngine.NO_WATER
                    && iv.water >= bot && iv.water <= top - 2 ? iv.water : TerrainEngine.NO_WATER;
                result.add(new Interval(bot, top, iv.kind, water, lava, iv.pillarCore, iv.pillarSalt));
                continue;
            }
            if (iv.kind == KIND_LAVA_TUBE) {
                int lava = iv.lava != TerrainEngine.NO_WATER && iv.lava >= bot && iv.lava <= top - 2 ? iv.lava : TerrainEngine.NO_WATER;
                result.add(new Interval(bot, top, iv.kind, TerrainEngine.NO_WATER, lava, iv.pillarCore, iv.pillarSalt));
                continue;
            }
            boolean blocked = false;
            for (int j = 0; j < voids.size(); j++) {
                if (i == j) continue;
                Interval vault = voids.get(j);
                if (!isSealedLavaVault(vault)) continue;
                int vMin = vault.bottom - shell;
                int vMax = vault.top + shell;
                if (top < vMin || bot > vMax) continue;
                if (bot < vMin - 2 && top > vMax + 2) {
                    int lowTop = vMin - 1;
                    int lowWater = iv.water != TerrainEngine.NO_WATER && iv.water <= lowTop - 2 ? iv.water : TerrainEngine.NO_WATER;
                    boolean lowStream = iv.glacialStream && lowWater != TerrainEngine.NO_WATER;
                    result.add(new Interval(bot, lowTop, iv.kind, lowWater, TerrainEngine.NO_WATER,
                        iv.pillarCore, iv.pillarSalt, lowStream));
                    bot = vMax + 1;
                } else if (bot < vMin - 2) {
                    top = vMin - 1;
                } else if (top > vMax + 2) {
                    bot = vMax + 1;
                } else {
                    blocked = true;
                    break;
                }
            }
            if (!blocked && top - bot >= 3) {
                int water = iv.water != TerrainEngine.NO_WATER && iv.water >= bot && iv.water <= top - 2 ? iv.water : TerrainEngine.NO_WATER;
                boolean stream = iv.glacialStream && water != TerrainEngine.NO_WATER;
                result.add(new Interval(bot, top, iv.kind, water, TerrainEngine.NO_WATER,
                    iv.pillarCore, iv.pillarSalt, stream));
            }
        }
        return result;
    }

    private static boolean isSealedLavaVault(Interval iv) {
        return iv.kind == KIND_MANTLE || (iv.lava != TerrainEngine.NO_WATER && iv.kind == KIND_CHAMBER);
    }

    static List<Interval> excludeNonLavaBand(List<Interval> voids, int bandMin, int bandMax) {
        if (voids.isEmpty()) return voids;
        List<Interval> filtered = null;
        for (int i = 0; i < voids.size(); i++) {
            Interval iv = voids.get(i);
            boolean preserve = iv.kind == KIND_MANTLE || iv.kind == KIND_LAVA_TUBE
                || (iv.kind == KIND_CHAMBER && iv.lava != TerrainEngine.NO_WATER);
            if (preserve || iv.top < bandMin || iv.bottom > bandMax) {
                if (filtered != null) filtered.add(iv);
                continue;
            }
            if (filtered == null) {
                filtered = new ArrayList<>(voids.size() + 1);
                for (int j = 0; j < i; j++) filtered.add(voids.get(j));
            }
            if (iv.bottom <= bandMin - 3) {
                int top = bandMin - 1;
                int water = iv.water != TerrainEngine.NO_WATER && iv.water <= top - 2 ? iv.water : TerrainEngine.NO_WATER;
                boolean stream = iv.glacialStream && water != TerrainEngine.NO_WATER;
                filtered.add(new Interval(iv.bottom, top, iv.kind, water, TerrainEngine.NO_WATER,
                    iv.pillarCore, iv.pillarSalt, stream));
            }
            if (iv.top >= bandMax + 3) {
                int bot = bandMax + 1;
                int water = iv.water != TerrainEngine.NO_WATER && iv.water >= bot && iv.water <= iv.top - 2 ? iv.water : TerrainEngine.NO_WATER;
                boolean stream = iv.glacialStream && water != TerrainEngine.NO_WATER;
                filtered.add(new Interval(bot, iv.top, iv.kind, water, TerrainEngine.NO_WATER,
                    iv.pillarCore, iv.pillarSalt, stream));
            }
        }
        return filtered == null ? voids : filtered;
    }

    private static List<Interval> excludeBand(List<Interval> voids, int bandMin, int bandMax) {
        if (voids.isEmpty()) return voids;
        List<Interval> filtered = null;
        for (int i = 0; i < voids.size(); i++) {
            Interval iv = voids.get(i);
            if (iv.top < bandMin || iv.bottom > bandMax) {
                if (filtered != null) filtered.add(iv);
                continue;
            }
            if (filtered == null) {
                filtered = new ArrayList<>(voids.size() + 1);
                for (int j = 0; j < i; j++) filtered.add(voids.get(j));
            }
            if (iv.bottom <= bandMin - 3) {
                int top = bandMin - 1;
                int water = iv.water != TerrainEngine.NO_WATER && iv.water <= top - 2 ? iv.water : TerrainEngine.NO_WATER;
                int lava = iv.lava != TerrainEngine.NO_WATER && iv.lava <= top - 2 ? iv.lava : TerrainEngine.NO_WATER;
                boolean stream = iv.glacialStream && water != TerrainEngine.NO_WATER && lava == TerrainEngine.NO_WATER;
                filtered.add(new Interval(iv.bottom, top, iv.kind, water, lava,
                    iv.pillarCore, iv.pillarSalt, stream));
            }
            if (iv.top >= bandMax + 3) {
                int bot = bandMax + 1;
                int water = iv.water != TerrainEngine.NO_WATER && iv.water >= bot && iv.water <= iv.top - 2 ? iv.water : TerrainEngine.NO_WATER;
                int lava = iv.lava != TerrainEngine.NO_WATER && iv.lava >= bot && iv.lava <= iv.top - 2 ? iv.lava : TerrainEngine.NO_WATER;
                boolean stream = iv.glacialStream && water != TerrainEngine.NO_WATER && lava == TerrainEngine.NO_WATER;
                filtered.add(new Interval(bot, iv.top, iv.kind, water, lava,
                    iv.pillarCore, iv.pillarSalt, stream));
            }
        }
        return filtered == null ? voids : filtered;
    }

    /**
     * When a perched cave lake or lava river overlaps a deeper cavern/rift/megacavern below its floor,
     * carve out a solid stone bowl underside (3-5 blocks thick) instead of letting the perched fluid
     * merge down into the deep dry void below.
     */
    private static Interval protectFluidBasins(List<Interval> voids, Interval chamber, double wallRough) {
        if (voids.isEmpty()) return chamber;
        boolean hasFluid = false;
        for (int i = 0; i < voids.size(); i++) {
            Interval iv = voids.get(i);
            if (iv.water != TerrainEngine.NO_WATER || iv.lava != TerrainEngine.NO_WATER) {
                hasFluid = true;
                break;
            }
        }
        if (!hasFluid) return chamber;

        int belly = 3 + (int) Math.round(1.6 * clamp(0.5 + 0.5 * wallRough, 0.0, 1.0));
        for (int i = 0; i < voids.size(); i++) {
            Interval fluidIv = voids.get(i);
            if (fluidIv == null) continue;
            int fluidTop = fluidIv.lava != TerrainEngine.NO_WATER ? fluidIv.lava : fluidIv.water;
            if (fluidTop == TerrainEngine.NO_WATER) continue;
            boolean fluidIsLava = fluidIv.lava != TerrainEngine.NO_WATER;
            int effectiveBottom = fluidIv.bottom;
            for (int j = 0; j < voids.size(); j++) {
                if (i == j) continue;
                Interval other = voids.get(j);
                if (other == null) continue;
                boolean otherFluid = other.water != TerrainEngine.NO_WATER || other.lava != TerrainEngine.NO_WATER;
                boolean sameFluid = otherFluid && ((other.lava != TerrainEngine.NO_WATER) == fluidIsLava);
                // Preserve touching/overlapping intervals whose floor is 1 block lower (dry or fluid),
                // or 2 blocks lower when sharing the same fluid type, and anchor the protective stone bowl
                // cleanly beneath that merged floor so neither cavern is deleted nor breaches its bowl.
                if (other.top >= fluidIv.bottom - 1
                    && (other.bottom == fluidIv.bottom - 1
                        || (sameFluid && other.bottom == fluidIv.bottom - 2))) {
                    effectiveBottom = Math.min(effectiveBottom, other.bottom);
                }
            }
            int bowlBottom = effectiveBottom - belly;
            // Trim any deeper void interval so it stays cleanly underneath the stone bowl belly
            for (int j = 0; j < voids.size(); j++) {
                if (i == j) continue;
                Interval other = voids.get(j);
                if (other == null) continue;
                if (other.bottom < effectiveBottom && other.top >= bowlBottom) {
                    int trimmedTop = bowlBottom - 1;
                    if (trimmedTop - other.bottom >= 3) {
                        int ow = other.water != TerrainEngine.NO_WATER && other.water <= trimmedTop - 2
                            ? other.water : TerrainEngine.NO_WATER;
                        int ol = other.lava != TerrainEngine.NO_WATER && other.lava <= trimmedTop - 2
                            ? other.lava : TerrainEngine.NO_WATER;
                        boolean otherStream = other.glacialStream && ow != TerrainEngine.NO_WATER && ol == TerrainEngine.NO_WATER;
                        voids.set(j, new Interval(other.bottom, trimmedTop, other.kind, ow, ol,
                            other.pillarCore, other.pillarSalt, otherStream));
                    } else {
                        voids.set(j, null);
                    }
                }
            }
            if (chamber != null && chamber.bottom < effectiveBottom && chamber.top >= bowlBottom) {
                int trimmedTop = bowlBottom - 1;
                chamber = trimmedTop - chamber.bottom >= 3 ? new Interval(chamber.bottom, trimmedTop) : null;
            }
        }
        voids.removeIf(iv -> iv == null);
        return chamber;
    }

    private static Interval[] join(List<Interval> sorted) {
        if (sorted.isEmpty()) return EMPTY.faults;
        int count = 0;
        for (Interval current : sorted) {
            if (count != 0 && current.bottom <= sorted.get(count - 1).top + 1) {
                Interval prev = sorted.get(count - 1);
                boolean currentFluid = current.water != TerrainEngine.NO_WATER || current.lava != TerrainEngine.NO_WATER;
                boolean prevFluid = prev.water != TerrainEngine.NO_WATER || prev.lava != TerrainEngine.NO_WATER;
                // Never smear an upper perched fluid level down into a deeper dry cavern if floors differ significantly
                if (currentFluid && !prevFluid && prev.bottom < current.bottom - 2) {
                    sorted.set(count++, current);
                    continue;
                }
                byte kind = priorityKind(prev.kind, current.kind);
                int water = mergeLevel(prev.water, current.water);
                int lava = mergeLevel(prev.lava, current.lava);
                if (lava != TerrainEngine.NO_WATER && water != TerrainEngine.NO_WATER) {
                    water = TerrainEngine.NO_WATER;
                }
                float mergedCore = Math.max(prev.pillarCore, current.pillarCore);
                int mergedSalt = prev.pillarCore >= current.pillarCore ? prev.pillarSalt : current.pillarSalt;
                boolean mergedGlacialStream = false;
                if (kind == KIND_GLACIAL && water != TerrainEngine.NO_WATER) {
                    boolean prevWet = prev.water != TerrainEngine.NO_WATER;
                    boolean curWet = current.water != TerrainEngine.NO_WATER;
                    if (prevWet && curWet) {
                        if (prev.water > current.water) {
                            mergedGlacialStream = prev.glacialStream;
                        } else if (current.water > prev.water) {
                            mergedGlacialStream = current.glacialStream;
                        } else {
                            mergedGlacialStream = prev.glacialStream && current.glacialStream;
                        }
                    } else if (prevWet) {
                        mergedGlacialStream = prev.glacialStream;
                    } else if (curWet) {
                        mergedGlacialStream = current.glacialStream;
                    }
                }
                sorted.set(count - 1, new Interval(
                    prev.bottom, Math.max(current.top, prev.top),
                    kind, water, lava, mergedCore, mergedSalt, mergedGlacialStream));
            } else {
                sorted.set(count++, current);
            }
        }
        return sorted.subList(0, count).toArray(Interval[]::new);
    }

    private static byte priorityKind(byte a, byte b) {
        if (a == KIND_MANTLE || b == KIND_MANTLE) return KIND_MANTLE;
        if (a == KIND_GLACIAL || b == KIND_GLACIAL) return KIND_GLACIAL;
        if (a == KIND_MOUNTAIN_RIFT || b == KIND_MOUNTAIN_RIFT) return KIND_MOUNTAIN_RIFT;
        if (a == KIND_LAVA_TUBE || b == KIND_LAVA_TUBE) return KIND_LAVA_TUBE;
        if (a == KIND_CHAMBER || b == KIND_CHAMBER) return KIND_CHAMBER;
        return KIND_KARST;
    }

    private static int mergeLevel(int a, int b) {
        if (a == TerrainEngine.NO_WATER) return b;
        if (b == TerrainEngine.NO_WATER) return a;
        return Math.max(a, b);
    }

    public static final class ChunkCaves {
        static final ChunkCaves EMPTY = new ChunkCaves(new Object[0]);
        final Object[] slices;

        ChunkCaves(Object[] slices) {
            this.slices = slices;
        }
    }

    record MountainRift(int cx, int cz, double baseHalfLength, double baseHalfWidth, double angle, double curve,
                        boolean hasPool, double floorFrac, long bits) {}

    record GlacialCavern(int cx, int cz, double baseRx, double baseRz, double angle, double tierFrac,
                         boolean hasLake, long bits) {}

    record Field(double a, double b, double dipA, double dipB) {}

    public record Interval(int bottom, int top, byte kind, int water, int lava, float pillarCore, int pillarSalt,
                           boolean glacialStream) {
        public Interval(int bottom, int top) {
            this(bottom, top, KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false);
        }

        public Interval(int bottom, int top, byte kind, int water, int lava, boolean pillar) {
            this(bottom, top, kind, water, lava, pillar ? 0.65f : 0f, 0, false);
        }

        public Interval(int bottom, int top, byte kind, int water, int lava, float pillarCore, int pillarSalt) {
            this(bottom, top, kind, water, lava, pillarCore, pillarSalt, false);
        }

        public boolean pillar() {
            return pillarCore > 0f;
        }

        public boolean contains(int y) {
            return y >= bottom && y <= top;
        }
    }

    public record Column(Interval[] faults, Interval chamber, int lava, float chamberPillarCore,
                         int chamberPillarSalt, boolean wet, int x, int z) {
        public boolean pillar() {
            return chamberPillarCore > 0f;
        }

        public int at(int y) {
            if (chamber != null && chamber.contains(y)) {
                if (chamberPillarCore > 0f && pillarSolidAt(x, y, z, chamber.bottom, chamber.top, chamberPillarCore, chamberPillarSalt)) {
                    return PILLAR;
                }
                if (wet && y <= lava) return LAVA;
                return AIR;
            }
            if (chamber != null && wet && y == chamber.bottom - 1) return CRUST;
            for (Interval fault : faults) {
                if (chamber != null && wet && y <= lava + 1) break;
                if (fault.contains(y)) {
                    if (fault.pillarCore > 0f && pillarSolidAt(x, y, z, fault.bottom, fault.top, fault.pillarCore, fault.pillarSalt)) {
                        if (fault.kind == KIND_MANTLE) return PILLAR;
                        if (fault.kind == KIND_GLACIAL) return GLACIAL_PILLAR;
                        return SPELEOTHEM;
                    }
                    if (fault.lava != TerrainEngine.NO_WATER && y <= fault.lava) return LAVA;
                    if (fault.water != TerrainEngine.NO_WATER && y <= fault.water) return WATER;
                    return AIR;
                }
                if (fault.kind == KIND_MANTLE && (y == fault.bottom - 1 || y == fault.top + 1)) {
                    return MANTLE_CRUST;
                }
                if (fault.kind == KIND_GLACIAL && (y == fault.bottom - 1 || y == fault.top + 1)) {
                    return GLACIAL_CRUST;
                }
                if (fault.lava != TerrainEngine.NO_WATER && y == fault.bottom - 1 && y <= fault.lava) {
                    return CRUST;
                }
                if (fault.kind == KIND_LAVA_TUBE && (y == fault.bottom - 1 || y == fault.top + 1)) {
                    return TUBE_WALL;
                }
            }
            return SOLID;
        }

        public int waterSurfaceAt(int y) {
            for (Interval fault : faults) {
                if (fault.contains(y)) return fault.water;
            }
            return TerrainEngine.NO_WATER;
        }

        public boolean hasKind(byte kind) {
            for (Interval fault : faults) {
                if (fault.kind == kind) return true;
            }
            return false;
        }

        public boolean hasKindAt(int y, byte kind) {
            for (Interval fault : faults) {
                if (fault.kind == kind && fault.contains(y)) return true;
            }
            return false;
        }

        /** True only for v4+ open meandering subglacial river channels (never frozen cavern lakes or stacked caves). */
        public boolean isGlacialStreamAt(int y) {
            for (Interval fault : faults) {
                if (fault.glacialStream && fault.kind == KIND_GLACIAL && fault.contains(y)
                    && fault.water != TerrainEngine.NO_WATER && y <= fault.water) {
                    return true;
                }
            }
            return false;
        }
    }
}
