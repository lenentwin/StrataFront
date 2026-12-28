package dev.stratafront.world;

import dev.stratafront.terrain.AlpineShallows;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.RockStrata;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WaterfallStrata;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;

/**
 * Sculpts colossal self-contained high-altitude alpine lake-to-lake waterfalls during ChunkStatus.NOISE:
 * 1. A large upper alpine cirque lake (52..76m across) with watertight rock/snow rim and wide mossy spillway.
 * 2. A dramatic 100-650m vertical animated waterfall curtain plunging down a truly 3D-roughened,
 *    stratified, overhanging canyon amphitheater (zero vertical extrusion stripes).
 * 3. A massive 360-degree enclosed lower plunge-pool catch lake (68..96m across) with a boulder dam rim,
 *    a secret grotto behind the waterfall curtain, and a grand navigable cave passage boring straight
 *    from the lake shoreline into the mountain's deep cave network.
 */
public final class MountainWaterfallDecorator {
    /** Lazy block-state holder so pure geometry helpers run without initializing Minecraft Blocks. */
    private static final class Palette {
        static final BlockState AIR = Blocks.AIR.defaultBlockState();
        static final BlockState STONE = Blocks.STONE.defaultBlockState();
        static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
        static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
        static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
        static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
        static final BlockState SAND = Blocks.SAND.defaultBlockState();
        static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
        static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
        static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
        static final BlockState SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState();
        static final BlockState STATIC_WATER = CaveLiquids.water();
        static final BlockState STATIC_FALLING_WATER = Fluids.WATER.getFlowing(8, true)
            .createLegacyBlock()
            .setValue(CaveLiquids.STATIC, true);
        static final BlockState STATIC_SPILL_WATER = Fluids.WATER.getFlowing(7, false)
            .createLegacyBlock()
            .setValue(CaveLiquids.STATIC, true);
        static final BlockState DRIPSTONE_TIP = Blocks.POINTED_DRIPSTONE.defaultBlockState()
            .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
            .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP);
        static final BlockState DRIPSTONE_FRUSTUM = Blocks.POINTED_DRIPSTONE.defaultBlockState()
            .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
            .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.FRUSTUM);
        static final BlockState GLOW_LICHEN_CEIL = Blocks.GLOW_LICHEN.defaultBlockState()
            .setValue(GlowLichenBlock.getFaceProperty(Direction.UP), true);
        static final BlockState GLOW_LICHEN_FLOOR = Blocks.GLOW_LICHEN.defaultBlockState()
            .setValue(GlowLichenBlock.getFaceProperty(Direction.DOWN), true);
    }

    /**
     * V12 dry side viewing overlook window beside the waterfall amphitheater flank,
     * guaranteed strictly outside both watertight lake basins and clear of the waterfall curtain.
     */
    public record ViewWindow(
        int centerX,
        int centerZ,
        int shelfY,
        double sideSign,
        double alongMin,
        double alongMax,
        double acrossMin,
        double acrossMax,
        double minUpperDist,
        double minLowerDist
    ) {
        public boolean contains(int wx, int wz, double along, double across, double uDist, double lDist) {
            if (along < alongMin || along > alongMax) return false;
            double signedAcross = across * sideSign;
            if (signedAcross < acrossMin || signedAcross > acrossMax) return false;
            if (uDist < minUpperDist || lDist < minLowerDist) return false;
            return radialNorm(along, across) <= 1.0;
        }

        public double radialNorm(double along, double across) {
            double alongMid = 0.5 * (alongMin + alongMax);
            double alongHalf = Math.max(0.5, 0.5 * (alongMax - alongMin));
            double acrossMid = 0.5 * (acrossMin + acrossMax);
            double acrossHalf = Math.max(0.5, 0.5 * (acrossMax - acrossMin));
            return Math.hypot((along - alongMid) / alongHalf, (across * sideSign - acrossMid) / acrossHalf);
        }

        public double outerEdgeFactor(double across) {
            double span = Math.max(1.0, acrossMax - acrossMin);
            return Math.clamp((across * sideSign - acrossMin) / span, 0.0, 1.0);
        }
    }

    private MountainWaterfallDecorator() {}

    /**
     * Pure deterministic V12 side viewing-window geometry for a waterfall site:
     * picks one flank ({@code sideSign = (s.bits() & 1L) == 0L ? 1.0 : -1.0}), places a compact
     * dry rocky overlook at {@code along in [3.5, 11.5]} strictly outside both watertight lake rims
     * ({@code uDist >= upperRadius + 4.5}, {@code lDist >= lowerRadius + 2.5}) and well clear of the
     * waterfall curtain ({@code across * sideSign >= fallHalfWidth + 5.0}), elevated 7..12 blocks
     * above {@code lowerWaterY}.
     */
    public static ViewWindow viewWindowFor(MountainWaterfalls.Site s) {
        double sideSign = (s.bits() & 1L) == 0L ? 1.0 : -1.0;
        double alongMin = 3.5;
        double alongMax = 11.5;
        double alongMid = 0.5 * (alongMin + alongMax);
        double minUpperDist = s.upperRadius() + 4.5;
        double minLowerDist = s.lowerRadius() + 2.5;
        double minCurtainAcross = s.fallHalfWidth() + 5.0;

        double dx = s.dirX();
        double dz = s.dirZ();
        double px = -dz;
        double pz = dx;

        // Locate the natural dry flank immediately outside the warped lower plunge-pool rim at alongMid
        double da = alongMid - s.lowerRadius() * 0.88;
        double lowerRimAcross = Math.sqrt(Math.max(0.0, minLowerDist * minLowerDist - da * da));
        double startAcross = Math.max(minCurtainAcross, lowerRimAcross - 6.0);
        double clearAcross = Math.max(minCurtainAcross, lowerRimAcross + 6.0);
        for (double probe = startAcross; probe <= s.lowerRadius() + 22.0; probe += 0.5) {
            int wx = (int) Math.round(s.lipX() + alongMid * dx + probe * sideSign * px);
            int wz = (int) Math.round(s.lipZ() + alongMid * dz + probe * sideSign * pz);
            double uDist = AlpineShallows.distance(s, true, wx, wz);
            double lDist = AlpineShallows.distance(s, false, wx, wz);
            if (uDist >= minUpperDist + 1.0 && lDist >= minLowerDist + 1.0) {
                clearAcross = probe;
                break;
            }
        }

        double acrossMin = Math.max(minCurtainAcross, clearAcross);
        double acrossMax = acrossMin + 6.5;
        double acrossMid = 0.5 * (acrossMin + acrossMax);
        int centerX = (int) Math.round(s.lipX() + alongMid * dx + acrossMid * sideSign * px);
        int centerZ = (int) Math.round(s.lipZ() + alongMid * dz + acrossMid * sideSign * pz);
        for (int step = 0; step < 24; step++) {
            double uDist = AlpineShallows.distance(s, true, centerX, centerZ);
            double lDist = AlpineShallows.distance(s, false, centerX, centerZ);
            if (uDist >= minUpperDist && lDist >= minLowerDist) break;
            acrossMin += 1.0;
            acrossMax += 1.0;
            acrossMid += 1.0;
            centerX = (int) Math.round(s.lipX() + alongMid * dx + acrossMid * sideSign * px);
            centerZ = (int) Math.round(s.lipZ() + alongMid * dz + acrossMid * sideSign * pz);
        }

        int shelfY = s.lowerWaterY() + 7
            + (int) (TerrainNoise.unit(TerrainNoise.mix(s.bits() + 191L)) * 6.0);
        return new ViewWindow(
            centerX, centerZ, shelfY, sideSign,
            alongMin, alongMax, acrossMin, acrossMax,
            minUpperDist, minLowerDist
        );
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                             long seed, int x0, int z0) {
        int gx0 = Math.floorDiv(x0 - MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gx1 = Math.floorDiv(x0 + 15 + MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gz0 = Math.floorDiv(z0 - MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gz1 = Math.floorDiv(z0 + 15 + MountainWaterfalls.REACH, MountainWaterfalls.CELL);

        BlockPos.MutableBlockPos pos = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                MountainWaterfalls.Site site = MountainWaterfalls.siteAtCell(terrain, seed, gx, gz);
                if (site == null || !site.intersectsChunk(x0, z0)) continue;
                if (pos == null) pos = new BlockPos.MutableBlockPos();
                carveSiteInChunk(chunk, terrain, columns, site, seed, x0, z0, pos);
            }
        }
    }

    private static void carveSiteInChunk(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                         MountainWaterfalls.Site s, long seed, int x0, int z0,
                                         BlockPos.MutableBlockPos pos) {
        int minY = chunk.getMinY() + 4;
        int maxY = chunk.getMaxY() - 2;
        double dx = s.dirX();
        double dz = s.dirZ();
        double px = -dz;
        double pz = dx;
        double cdx = s.caveDirX();
        double cdz = s.caveDirZ();
        double cpx = -cdz;
        double cpz = cdx;
        long bits = s.bits();
        boolean shallows = terrain.settings().alpineShallowsEnabled();
        boolean useStrata = terrain.settings().waterfallStrataEnabled() && vanillaOrePalette();
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();
        ViewWindow viewWindow = waterWindTraces ? viewWindowFor(s) : null;

        double lowerRimOuter = s.lowerRadius() + 20.0;
        double wallOuter = s.lowerRadius() + 30.0;
        double upperRimOuter = s.upperRadius() + 18.0;
        double phase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 81L)) * Math.PI * 2.0;
        double phase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 82L)) * Math.PI * 2.0;
        double cavePhase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 83L)) * Math.PI * 2.0;
        double cavePhase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 84L)) * Math.PI * 2.0;
        double invDrop = 1.0 / Math.max(1.0, s.drop());

        // Cave origin sits just inside the lower lake rim along (caveDirX, caveDirZ)
        double caveStartX = s.lowerX() + cdx * (s.lowerRadius() - 6.0);
        double caveStartZ = s.lowerZ() + cdz * (s.lowerRadius() - 6.0);

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;

                double uDist = AlpineShallows.distance(s, true, wx, wz);
                double lDist = AlpineShallows.distance(s, false, wx, wz);

                double relX = wx - s.lipX();
                double relZ = wz - s.lipZ();
                double along = relX * dx + relZ * dz;
                double across = relX * px + relZ * pz;

                // Cave tunnel local coordinates
                double cRelX = wx - caveStartX;
                double cRelZ = wz - caveStartZ;
                double caveAlong = cRelX * cdx + cRelZ * cdz;
                double caveAcrossRaw = cRelX * cpx + cRelZ * cpz;
                boolean nearCave = caveAlong >= -8.0 && caveAlong <= s.caveLength() + 10.0
                    && Math.abs(caveAcrossRaw) <= s.caveRadius() + 14.0;

                boolean inLowerZone = lDist <= wallOuter && along >= -2.0;
                boolean inUpperZone = uDist <= upperRimOuter;
                boolean inSpillway = Math.abs(across) <= s.fallHalfWidth() + 0.6
                    && along >= -s.upperRadius() * 0.35 && along <= 1.8;
                boolean inFallCurtain = Math.abs(across) <= s.fallHalfWidth() + 2.2
                    && along >= -2.2 && along <= 6.5;
                boolean inBehindGrotto = Math.abs(across) <= s.fallHalfWidth() + 5.5
                    && along >= -13.5 && along <= 2.5;
                boolean inViewWindow = viewWindow != null
                    && viewWindow.contains(wx, wz, along, across, uDist, lDist);

                if (!inLowerZone && !inUpperZone && !inSpillway && !inFallCurtain && !inBehindGrotto && !nearCave && !inViewWindow) {
                    continue;
                }

                // One lazy rock profile per column, shared by the canyon and curtain.
                WaterfallStrata.Column strata = null;
                int skinBottom = s.lowerWaterY() + (nearCave ? 17 : inBehindGrotto ? 13 : 1);
                int skinTop = s.upperWaterY() - 3;
                ColumnBlocks col = columns[lz * 16 + lx];
                int natTop = col.top();
                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);
                boolean snowyUpper = ColumnBlocks.isSnowSurface(terrain, seed, terrain.sample(wx, wz), wx, wz);

                // =========================================================================
                // PART A: Upper Alpine Cirque Lake (3x larger, terraced natural shore, anchored foundation)
                // Runs BEFORE the lower amphitheater 3D cutout so its front foundation face gets sculpted
                // into a 3D craggy cliff rather than leaving a flat vertical dam wall!
                // =========================================================================
                if (inUpperZone && !inSpillway) {
                    int uwY = s.upperWaterY();
                    if (uDist <= s.upperRadius()) {
                        var profile = AlpineShallows.sample(s, true, wx, wz, uDist, shallows);
                        int bedY = Math.max(minY + 4, uwY - profile.depth());
                        int originalBedY = Math.max(minY + 4, uwY - profile.originalDepth());
                        int baseY = Math.max(minY, Math.min(originalBedY - 6, Math.min(natTop - 2, s.lowerWaterY())));
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz),
                            harmonizedBasinBed(terrain, col.terrainColumn(), wx, bedY, wz, h,
                                profile.sediment(), waterWindTraces, uDist > s.upperRadius() - 4.0));
                        for (int y = bedY + 1; y <= uwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 20));
                        for (int y = uwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                        }
                    } else if (!(along > 6.0 && lDist < s.lowerRadius() + 8.0)) {
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 61L, wx, wz, 8.0);
                        double pastShore = uDist - s.upperRadius();
                        double rimSpan = Math.max(1.0, upperRimOuter - s.upperRadius());
                        double t = Math.min(1.0, Math.max(0.0, (pastShore - 2.5) / (rimSpan - 2.5)));
                        double sCurve = t * t * (3.0 - 2.0 * t);
                        int innerRim = uwY + 2 + (int) Math.round(rimN * 2.0);
                        // Smooth continuous blend between lake shore rim and surrounding mountainside (zero floating balcony!)
                        int targetY = pastShore <= 2.5
                            ? innerRim
                            : (int) Math.round(innerRim + (natTop - innerRim) * sCurve);
                        if (natTop < targetY) {
                            int fillFrom = Math.max(minY, Math.min(natTop - 2, s.lowerWaterY()));
                            for (int y = fillFrom; y <= targetY; y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, pastShore < 4.0));
                            }
                            if (targetY >= minY) {
                                chunk.setBlockState(pos.set(wx, targetY, wz),
                                    snowyUpper ? Palette.SNOW_BLOCK : ((h & 3L) == 0L ? Palette.MOSS : rockBlock(h, targetY, pastShore < 4.0)));
                            }
                        } else if (natTop > targetY + 1) {
                            // Uphill cirque bank slopes smoothly up into the mountain without an abrupt step
                            for (int y = targetY + 1; y <= Math.min(maxY, natTop + 2); y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                            }
                            if (targetY >= minY) {
                                chunk.setBlockState(pos.set(wx, targetY, wz),
                                    snowyUpper ? Palette.SNOW_BLOCK : rockBlock(h, targetY, pastShore < 4.0));
                            }
                        }
                    }
                }

                // =========================================================================
                // PART B: Lower Plunge-Pool Catch Lake + True 3D Rough Canyon & Back Cliff Walls
                // =========================================================================
                if (inLowerZone) {
                    int lwY = s.lowerWaterY();
                    int uwY = s.upperWaterY();
                    int clearTop = Math.min(maxY, Math.max(natTop + 2, inUpperZone ? uwY + 16 : lwY + 10));

                    // 1. Lower lake basin & watertight 360-degree mossy boulder dam rim
                    if (lDist <= s.lowerRadius() && along >= 0.4) {
                        var profile = AlpineShallows.sample(s, false, wx, wz, lDist, shallows);
                        int bedY = Math.max(minY + 4, lwY - profile.depth());
                        int originalBedY = Math.max(minY + 4, lwY - profile.originalDepth());
                        // Keep the entire old foundation, even where the new shelf is shallower.
                        int baseY = Math.max(minY, originalBedY - 6);
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz),
                            harmonizedBasinBed(terrain, col.terrainColumn(), wx, bedY, wz, h,
                                profile.sediment(), waterWindTraces, lDist > s.lowerRadius() - 4.0));
                        for (int y = bedY + 1; y <= lwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.STATIC_WATER);
                        }
                    } else if (lDist <= lowerRimOuter && along >= 0.2) {
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 51L, wx, wz, 8.5);
                        double pastShore = lDist - s.lowerRadius();
                        int innerDamTop = lwY + 2 + (int) Math.round(rimN * 2.5);
                        // Smooth outer rock/talus embankment skirt so the dam blends seamlessly into downhill terrain!
                        double blendT = Math.min(1.0, Math.max(0.0, (pastShore - 3.5) / (lowerRimOuter - s.lowerRadius() - 3.5)));
                        blendT = blendT * blendT * (3.0 - 2.0 * blendT);
                        int targetTop = pastShore <= 3.5
                            ? innerDamTop
                            : (int) Math.round(innerDamTop + (natTop - innerDamTop) * blendT);
                        if (targetTop > natTop) {
                            int fillFrom = Math.max(minY, natTop - 2);
                            for (int y = fillFrom; y <= targetTop; y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y >= targetTop - 2));
                            }
                            if (pastShore >= 1.2 && targetTop >= minY) {
                                BlockState cap = blendT > 0.35 && !snowyUpper
                                    ? ((h & 3L) == 0L ? Palette.MOSS : Palette.GRASS)
                                    : ((h & 7L) == 0L ? Palette.MOSS : (rimN > 0.55 ? Palette.MOSSY_COBBLE : (snowyUpper ? Palette.SNOW_BLOCK : Palette.GRASS)));
                                chunk.setBlockState(pos.set(wx, targetTop, wz), cap);
                                if (cap == Palette.GRASS && targetTop - 1 >= minY) {
                                    chunk.setBlockState(pos.set(wx, targetTop - 1, wz), Palette.DIRT);
                                }
                            }
                        }
                    }

                    // 2. Truly 3D rough, stratified, overhanging amphitheater sky cutout above lwY
                    // Both the radial canyon wall AND the waterfall back wall are 3D-modulated along Y
                    // (ZERO flat vertical dam walls, ZERO vertical extrusion stripes, ZERO upper-lake undercut!).
                    if (lDist <= s.lowerRadius() - 10.5 && along >= 22.0) {
                        // Deep interior of the huge lower lake well clear of the back cliff (fast path)
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                        }
                    } else if (along >= -1.5) {
                        // 3D height-modulated rough cliff wall (sampled every 4 blocks in Y + per-block micro crag)
                        int startY = (lDist <= s.lowerRadius()) ? (lwY + 1) : (lwY + 5);
                        if (startY <= clearTop) {
                            double frontBias = along > s.lowerRadius() * 0.45 ? 5.5 : 0.0;
                            boolean inUpperBasinFootprint = uDist <= s.upperRadius() + 2.8;

                            int sampleY0 = startY;
                            double r0 = roughWallRadius(s, bits, wx, wz, sampleY0, lwY, invDrop, phase1, phase2, frontBias);
                            double b0 = roughBackWallAlong(s, bits, wx, wz, across, sampleY0, lwY, invDrop, phase1, phase2);
                            int sampleY1 = sampleY0 + 4;
                            double r1 = roughWallRadius(s, bits, wx, wz, sampleY1, lwY, invDrop, phase1, phase2, frontBias);
                            double b1 = roughBackWallAlong(s, bits, wx, wz, across, sampleY1, lwY, invDrop, phase1, phase2);

                            BlockState belowStart = chunk.getBlockState(pos.set(wx, startY - 1, wz));
                            boolean prevSolid = isSolidRockBlock(belowStart);
                            boolean prevAir = belowStart.isAir();
                            for (int y = startY; y <= clearTop; y++) {
                                if (y > sampleY1) {
                                    sampleY0 = sampleY1;
                                    r0 = r1;
                                    b0 = b1;
                                    sampleY1 = sampleY0 + 4;
                                    r1 = roughWallRadius(s, bits, wx, wz, sampleY1, lwY, invDrop, phase1, phase2, frontBias);
                                    b1 = roughBackWallAlong(s, bits, wx, wz, across, sampleY1, lwY, invDrop, phase1, phase2);
                                }
                                double fracY = (y - sampleY0) * 0.25;
                                double smoothR = r0 + (r1 - r0) * fracY;
                                double smoothBack = b0 + (b1 - b0) * fracY;
                                double micro = (((TerrainNoise.mix(h ^ (y * 0x9e3779b97f4a7c15L)) & 15L) / 15.0) - 0.5) * 2.2;
                                // Never breach the watertight upper lake basin or its immediate lip rock
                                boolean protectLip = inUpperBasinFootprint && y >= uwY - 14 && y <= uwY + 4;
                                boolean carveAir = !protectLip
                                    && lDist < smoothR + micro
                                    && along > smoothBack + micro * 0.65;

                                BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                                boolean curSolid = isSolidRockBlock(cur);

                                if (carveAir) {
                                    if (!cur.isAir()) {
                                        chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                                    }
                                    // Decorate ONLY genuinely exposed solid rock ledges (never write moss into empty sky air!)
                                    if (curSolid && prevSolid && y - 1 >= lwY + 2 && y <= Math.max(natTop, uwY + 4)) {
                                        long lh = h ^ (y * 0xbf58476d1ce4e5b9L);
                                        BlockState ledge = (lh & 3L) == 0L ? Palette.MOSS
                                            : ((lh & 3L) == 1L ? Palette.MOSSY_COBBLE : ((lh & 7L) == 2L ? Palette.TUFF : Palette.ANDESITE));
                                        chunk.setBlockState(pos.set(wx, y - 1, wz), ledge);
                                    }
                                    prevAir = true;
                                    prevSolid = false;
                                } else {
                                    // Natural overhang lip: hang a stalactite ONLY underneath real solid rock into real air
                                    if (curSolid && prevAir && y <= Math.max(natTop, uwY + 4)) {
                                        long oh = h ^ (y * 0x94d049bb133111ebL);
                                        if ((oh & 7L) == 0L && y - 1 > lwY + 3) {
                                            BlockState below = chunk.getBlockState(pos.set(wx, y - 1, wz));
                                            if (below.isAir()) {
                                                chunk.setBlockState(pos.set(wx, y - 1, wz), Palette.DRIPSTONE_TIP);
                                            }
                                        }
                                    }
                                    if (curSolid && y <= Math.max(natTop, uwY + 4)) {
                                        // Keep the exact OFF host, including the original fourth-block
                                        // replacement. Vanilla ore features run *after* this pass.
                                        boolean repaint = (lDist < smoothR + 3.2 || along > smoothBack - 3.2)
                                            && ((h ^ (y * 0xd1b54a32d192ed03L)) & 3L) == 0L;
                                        BlockState original = repaint ? rockBlock(h, y,
                                            y < lwY + 32 || Math.abs(across) < s.fallHalfWidth() + 10) : cur;
                                        // Intersect BOTH cut constraints: only the first four blocks
                                        // behind the actual sculpted face, never the buried fill.
                                        if (useStrata && y >= skinBottom && y <= skinTop && !protectLip
                                            && lDist <= smoothR + micro + 4 && along >= smoothBack + micro * 0.65 - 4
                                            && isStrataHost(cur)) {
                                            if (strata == null) strata = sampleStrata(s, terrain, wx, wz, waterWindTraces);
                                            BlockState layer = stratum(strata, y, original);
                                            if (layer != cur) chunk.setBlockState(pos.set(wx, y, wz), layer);
                                        } else if (repaint) {
                                            chunk.setBlockState(pos.set(wx, y, wz), original);
                                        }
                                    }
                                    prevAir = cur.isAir();
                                    prevSolid = curSolid;
                                }
                            }
                        }
                    }
                }

                // =========================================================================
                // PART C: Wide Spillway Notch & 100-650m Vertical Waterfall Curtain
                // =========================================================================
                if (inSpillway) {
                    int uwY = s.upperWaterY();
                    int bedY = uwY - 2;
                    int baseY = along <= 0.6 ? Math.max(minY, Math.min(bedY - 6, s.lowerWaterY() + 8)) : Math.max(minY, bedY - 5);
                    // The outlet footing covers the back wall. Match its exposed end
                    // to the same strata without touching the actual spillway bed.
                    int exposed = Math.max(skinBottom, s.lowerWaterY() + 13);
                    if (useStrata && along >= -3 && strata == null) strata = sampleStrata(s, terrain, wx, wz, waterWindTraces);
                    for (int y = baseY; y <= bedY; y++) {
                        BlockState rock = rockBlock(h, y, y == bedY);
                        if (useStrata && along >= -3 && y >= exposed && y <= skinTop) {
                            rock = stratum(strata, y, rock);
                        }
                        chunk.setBlockState(pos.set(wx, y, wz), rock);
                    }
                    chunk.setBlockState(pos.set(wx, uwY - 1, wz), Palette.STATIC_WATER);
                    chunk.setBlockState(pos.set(wx, uwY, wz), along >= -1.5 ? Palette.STATIC_SPILL_WATER : Palette.STATIC_WATER);
                    int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 14));
                    for (int y = uwY + 1; y <= clearTop; y++) {
                        chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                    }
                }

                if (inFallCurtain) {
                    int uwY = s.upperWaterY();
                    int lwY = s.lowerWaterY();
                    double edgeDist = Math.abs(across);
                    double curtainNoise = TerrainNoise.simplex(bits + 91L, wx, wz, 5.5) * 0.55;
                    if (along < 0.6 && edgeDist <= s.fallHalfWidth() + 1.8) {
                        // Rough wet mossy cliff face behind the waterfall curtain (leaving behind-curtain grotto open below!)
                        int topWall = uwY - 2;
                        int botWall = Math.max(minY, lwY + 10);
                        int exposed = Math.max(skinBottom, lwY + 13);
                        if (useStrata && strata == null) strata = sampleStrata(s, terrain, wx, wz, waterWindTraces);
                        for (int y = botWall; y <= topWall; y++) {
                            double bump = TerrainNoise.simplex(bits + 92L, wx + y * 0.25, wz - y * 0.25, 9.0);
                            if (along < 0.2 + bump * 0.55) {
                                BlockState rock = rockBlock(h, y, true);
                                if (useStrata && y >= exposed && y <= skinTop) rock = stratum(strata, y, rock);
                                chunk.setBlockState(pos.set(wx, y, wz), rock);
                            }
                        }
                    } else if (along >= 0.6 && along <= 2.85 + curtainNoise && edgeDist <= s.fallHalfWidth() + curtainNoise) {
                        int topY = Math.min(maxY, uwY);
                        int botY = Math.max(minY, lwY + 1);
                        for (int y = botY; y <= topY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.STATIC_FALLING_WATER);
                        }
                        if (lwY >= minY) {
                            chunk.setBlockState(pos.set(wx, lwY, wz), Palette.STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 10));
                        for (int y = topY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                        }
                    } else if (along > 2.85 && along <= 6.2 && edgeDist <= s.fallHalfWidth() + 1.8) {
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 8));
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
                        }
                    }
                }

                // =========================================================================
                // PART D: Secret Wet Grotto Behind the Waterfall Curtain
                // =========================================================================
                if (inBehindGrotto) {
                    int lwY = s.lowerWaterY();
                    double gCenterAlong = -5.5;
                    double gHalfAlong = 7.2;
                    double gHalfAcross = s.fallHalfWidth() + 4.2;
                    double gNorm = Math.hypot((along - gCenterAlong) / gHalfAlong, across / gHalfAcross)
                        + TerrainNoise.simplex(bits + 101L, wx, wz, 6.0) * 0.16;
                    if (gNorm < 1.0 && along < 0.6) {
                        double arch = Math.sqrt(Math.max(0.0, 1.0 - gNorm * gNorm));
                        int roofY = lwY + 2 + (int) Math.round(arch * 8.5);
                        int floorY = along > -3.5 ? (lwY - 2) : (lwY + (gNorm > 0.65 ? 1 : 0));
                        floorY = Math.max(minY + 2, floorY);
                        roofY = Math.min(maxY - 2, roofY);
                        for (int y = floorY - 2; y <= floorY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), (y == floorY && (h & 3L) == 0L) ? Palette.MOSS : rockBlock(h, y, true));
                        }
                        for (int y = floorY + 1; y <= roofY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), y <= lwY ? Palette.STATIC_WATER : Palette.AIR);
                        }
                        if (roofY > lwY + 3) {
                            if ((h & 15L) == 0L) {
                                chunk.setBlockState(pos.set(wx, roofY, wz), Palette.DRIPSTONE_TIP);
                            } else if ((h & 15L) == 5L) {
                                chunk.setBlockState(pos.set(wx, roofY, wz), Palette.GLOW_LICHEN_CEIL);
                            }
                        }
                    }
                }

                // =========================================================================
                // PART E: Grand Navigable Cave Passage Opening Directly Off the Lower Lake
                // =========================================================================
                if (nearCave && caveAlong >= -5.0 && caveAlong <= s.caveLength() + 4.0) {
                    carveLakeCaveTunnel(chunk, s, wx, wz, caveAlong, caveAcrossRaw,
                        cavePhase1, cavePhase2, bits, h, minY, maxY, pos);
                }

                // =========================================================================
                // PART F: V12 Dry Side Viewing Window Shelf (strictly outside basins & curtain)
                // =========================================================================
                if (inViewWindow && !inSpillway && !inFallCurtain && !inBehindGrotto) {
                    applyViewWindowShelf(chunk, terrain, col.terrainColumn(), viewWindow,
                        wx, wz, along, across, natTop, h, minY, maxY, pos);
                }
            }
        }
    }

    private static double roughWallRadius(MountainWaterfalls.Site s, long bits,
                                          int wx, int wz, int y, int lwY, double invDrop,
                                          double phase1, double phase2, double frontBias) {
        double t = Math.max(0.0, Math.min(1.0, (y - lwY) * invDrop));
        // Natural bell-funnel canyon profile: wider near sky, subtly undercut in the misty middle
        double flare = 11.5 * t * t + 3.4 * Math.sin(t * Math.PI) + frontBias * (0.35 + 0.65 * t);
        // Horizontal rock strata bedding planes & ledges
        double strata = 2.8 * Math.sin(y * 0.13 + phase1) + 1.5 * Math.sin(y * 0.34 + phase2);
        // 3D height-shifted simplex billows so cliffs are genuinely craggy with zero vertical ruler stripes
        double billow = TerrainNoise.simplex(bits + 71L, wx + y * 0.42, wz - y * 0.36, 17.0) * 5.6
            + TerrainNoise.simplex(bits + 72L, wx - y * 0.72, wz + y * 0.62, 7.2) * 2.7;
        return s.lowerRadius() + flare + strata + billow;
    }

    /**
     * 3D-sculpted concave cliff face behind the waterfall curtain:
     * curves forward into rugged flanking buttresses, steps out into a natural talus foot near the plunge pool,
     * and carries multi-octave 3D rock billows & horizontal ledges (eliminates flat dam-wall planes).
     */
    private static double roughBackWallAlong(MountainWaterfalls.Site s, long bits,
                                             int wx, int wz, double across, int y,
                                             int lwY, double invDrop,
                                             double phase1, double phase2) {
        double t = Math.max(0.0, Math.min(1.0, (y - lwY) * invDrop));
        double absAcross = Math.abs(across);
        // Concave amphitheater curve wrapping naturally around the waterfall curtain
        double sideCurve = Math.min(14.0, (across * across) * 0.015);
        // Outward-sloping geological talus foot at the bottom (prevents undercutting & grounds the cliff solidly)
        double sideWeight = Math.min(1.0, absAcross / Math.max(4.0, s.fallHalfWidth() + 3.0));
        double footButtress = (1.0 - t) * (1.0 - t) * 6.5 * sideWeight;
        // 3D height-shifted rock crags + stepped horizontal strata ledges
        double billow = TerrainNoise.simplex(bits + 75L, wx + y * 0.40, wz - y * 0.36, 15.0) * 4.8
            + TerrainNoise.simplex(bits + 76L, wx - y * 0.68, wz + y * 0.60, 6.8) * 2.4;
        double strata = 2.3 * Math.sin(y * 0.14 + phase1) + 1.2 * Math.sin(y * 0.36 + phase2);
        // Keep the central waterfall chute unobstructed while still giving its immediate rock cheeks craggy relief
        double curtainZone = 1.0 - Math.min(1.0, Math.max(0.0, (absAcross - s.fallHalfWidth() - 0.8) / 5.5));
        double rawAlong = 1.2 + sideCurve + footButtress + (billow + strata) * (0.32 + 0.68 * (1.0 - curtainZone));
        if (curtainZone > 0.65) {
            return Math.min(rawAlong, 0.55);
        }
        return rawAlong;
    }

    private static void carveLakeCaveTunnel(ChunkAccess chunk, MountainWaterfalls.Site s,
                                            int wx, int wz, double caveAlong, double caveAcrossRaw,
                                            double p1, double p2, long bits, long h,
                                            int minY, int maxY, BlockPos.MutableBlockPos pos) {
        // Sinuous horizontal meander so the tunnel feels sculpted by subterranean water
        double meander = Math.sin(caveAlong * 0.085 + p1) * 5.5 + Math.cos(caveAlong * 0.19 + p2) * 2.2;
        double across = caveAcrossRaw - meander;

        double progress = Math.max(0.0, Math.min(1.0, caveAlong / Math.max(1.0, s.caveLength())));
        // Wide grand portal at the lake shoreline, tapering organically as it bores deeper into caves
        double rx = s.caveRadius() * (1.32 - 0.34 * progress)
            + TerrainNoise.simplex(bits + 111L, wx, wz, 9.0) * 1.9;
        double ry = s.caveRadius() * (1.18 - 0.24 * progress)
            + TerrainNoise.simplex(bits + 112L, wx, wz, 10.5) * 1.6;

        double absAcross = Math.abs(across);
        if (absAcross >= rx) return;

        double lwY = s.lowerWaterY();
        // Flat flooded entrance for the first ~14 blocks so players can swim/boat straight in, then descending into deep caves
        double descent = Math.max(0.0, caveAlong - 12.0) * s.caveSlope();
        double verticalWave = Math.sin(caveAlong * 0.11 + p2) * 1.6;
        double centerY = lwY + 2.2 - descent + verticalWave;

        double xNorm = absAcross / Math.max(1.0, rx);
        double arch = Math.sqrt(Math.max(0.0, 1.0 - xNorm * xNorm));
        // Flatten floor slightly while keeping a tall cathedral arch ceiling
        double roughCeil = TerrainNoise.simplex(bits + 113L, wx + centerY * 0.3, wz - centerY * 0.3, 6.5) * 1.8;
        double roughFloor = TerrainNoise.simplex(bits + 114L, wx - centerY * 0.2, wz + centerY * 0.2, 7.5) * 1.1;

        int floorY = Math.max(minY + 2, (int) Math.round(centerY - ry * 0.48 * arch + roughFloor));
        int ceilY = Math.min(maxY - 2, (int) Math.round(centerY + ry * 1.05 * arch + roughCeil));
        if (ceilY <= floorY + 1) return;

        // Smooth end taper at the far end of the tunnel (so if it doesn't hit a karst chamber, it ends as a natural rounded cavern)
        if (caveAlong > s.caveLength() - 6.0) {
            double endFrac = Math.max(0.0, (s.caveLength() + 2.0 - caveAlong) / 8.0);
            int mid = (floorY + ceilY) / 2;
            floorY = (int) Math.round(mid - (mid - floorY) * endFrac);
            ceilY = (int) Math.round(mid + (ceilY - mid) * endFrac);
            if (ceilY <= floorY + 1) return;
        }

        // Flood only the first 16 blocks at lake level so water stays cleanly inside the grotto entrance
        boolean floodedMouth = caveAlong <= 16.0;
        for (int y = floorY; y <= ceilY; y++) {
            if (floodedMouth && y <= (int) lwY) {
                chunk.setBlockState(pos.set(wx, y, wz), Palette.STATIC_WATER);
            } else {
                chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
            }
        }

        // Only replace solid ground right underneath with wet mossy cave floor (never seal over an existing deeper cave!)
        BlockState below = chunk.getBlockState(pos.set(wx, floorY - 1, wz));
        if (!below.isAir() && below.getBlock() != Blocks.WATER && below.getBlock() != Blocks.LAVA) {
            long fh = h ^ (floorY * 0x9e3779b97f4a7c15L);
            BlockState floorMat = floodedMouth
                ? bedBlock(fh)
                : ((fh & 3L) == 0L ? Palette.MOSS : ((fh & 3L) == 1L ? Palette.MOSSY_COBBLE : rockBlock(h, floorY - 1, true)));
            chunk.setBlockState(pos.set(wx, floorY - 1, wz), floorMat);
            if (!floodedMouth && (fh & 15L) == 2L && floorY < ceilY) {
                chunk.setBlockState(pos.set(wx, floorY, wz), Palette.GLOW_LICHEN_FLOOR);
            }
        }

        // Atmospheric ceiling dripstone & glow lichen inviting exploration
        BlockState above = chunk.getBlockState(pos.set(wx, ceilY + 1, wz));
        if (!above.isAir() && above.getBlock() != Blocks.WATER && ceilY - floorY >= 5) {
            long ch = h ^ (ceilY * 0xbf58476d1ce4e5b9L);
            if ((ch & 15L) == 0L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), Palette.DRIPSTONE_FRUSTUM);
                if (ceilY - 1 > floorY + 2) {
                    chunk.setBlockState(pos.set(wx, ceilY - 1, wz), Palette.DRIPSTONE_TIP);
                }
            } else if ((ch & 15L) == 4L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), Palette.DRIPSTONE_TIP);
            } else if ((ch & 15L) == 9L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), Palette.GLOW_LICHEN_CEIL);
            }
        }
    }

    /**
     * Smooths a compact 3-5 block dry rocky overlook terrace inside {@link ViewWindow} strictly where solid
     * natural rock already stands at and beneath {@code shelfY} (never creating floating balconies, never
     * breaking into the cave/grotto or cutting into water), with 1-2 framing boulders on the outer rim.
     */
    private static void applyViewWindowShelf(ChunkAccess chunk, TerrainEngine terrain, TerrainEngine.Column column,
                                             ViewWindow window, int wx, int wz, double along, double across,
                                             int natTop, long h, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int shelfY = window.shelfY();
        if (natTop < shelfY - 2 || shelfY < minY + 3 || shelfY + 6 > maxY) return;
        if (!isSolidRockBlock(chunk.getBlockState(pos.set(wx, shelfY, wz)))
            || !isSolidRockBlock(chunk.getBlockState(pos.set(wx, shelfY - 1, wz)))
            || !isSolidRockBlock(chunk.getBlockState(pos.set(wx, shelfY - 2, wz)))) {
            return;
        }
        for (int y = shelfY + 1; y <= shelfY + 5; y++) {
            if (!chunk.getBlockState(pos.set(wx, y, wz)).getFluidState().isEmpty()) {
                return;
            }
        }

        RockStrata.Contact contact = terrain.rockContactAt(wx, shelfY, wz, column);
        BlockState floor = contact.inLens()
            ? (contact.darkAccent() ? Palette.TUFF : Palette.ANDESITE)
            : ((h & 3L) == 0L ? Palette.MOSSY_COBBLE : ((h & 3L) == 1L ? Palette.ANDESITE : rockBlock(h, shelfY, true)));
        chunk.setBlockState(pos.set(wx, shelfY, wz), floor);

        double radial = window.radialNorm(along, across);
        double outerBias = window.outerEdgeFactor(across);
        boolean framingBoulder = outerBias > 0.62 && radial >= 0.65 && (h & 3L) == 0L;
        if (framingBoulder) {
            BlockState boulder = contact.inLens()
                ? (contact.darkAccent() ? Palette.TUFF : Palette.ANDESITE)
                : ((h & 16L) == 0L ? Palette.MOSSY_COBBLE : Palette.ANDESITE);
            int topB = shelfY + ((h & 8L) == 0L ? 2 : 1);
            for (int y = shelfY + 1; y <= topB; y++) {
                chunk.setBlockState(pos.set(wx, y, wz), boulder);
            }
            for (int y = topB + 1; y <= shelfY + 5; y++) {
                chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
            }
            return;
        }

        int headClear = radial <= 0.55 ? 5 : 4;
        for (int y = shelfY + 1; y <= shelfY + headClear; y++) {
            chunk.setBlockState(pos.set(wx, y, wz), Palette.AIR);
        }
    }

    private static boolean isSolidRockBlock(BlockState state) {
        return !state.isAir()
            && state.getBlock() != Blocks.WATER
            && state.getBlock() != Blocks.LAVA
            && state.getBlock() != Blocks.POINTED_DRIPSTONE
            && state.getBlock() != Blocks.GLOW_LICHEN;
    }

    // Unlike the original broad solidity test, new paint must never replace ore,
    // snow, plants, soil, dripstone, fluids or the sediment of an alpine shelf.
    private static boolean isStrataHost(BlockState state) {
        return state == Palette.STONE || state == Palette.ANDESITE || state == Palette.TUFF || state == Palette.COBBLESTONE
            || state == Palette.MOSSY_COBBLE || state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE)
            || state.is(Blocks.DEEPSLATE);
    }

    // Check once per intersecting site/chunk. If a data pack changes the relevant
    // vanilla ore tags for any of our hosts, fall back to the original rock entirely.
    private static boolean vanillaOrePalette() {
        return stoneHost(Palette.STONE) && stoneHost(Palette.ANDESITE) && stoneHost(Blocks.DIORITE.defaultBlockState())
            && stoneHost(Blocks.GRANITE.defaultBlockState()) && rubble(Palette.COBBLESTONE) && rubble(Palette.MOSSY_COBBLE)
            && Palette.TUFF.is(BlockTags.BASE_STONE_OVERWORLD) && Palette.TUFF.is(BlockTags.HEIGHT_SPECIFIC_ORE_REPLACEABLES)
            && !Palette.TUFF.is(BlockTags.STONE_ORE_REPLACEABLES) && !Palette.TUFF.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES);
    }

    private static boolean stoneHost(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD) && state.is(BlockTags.STONE_ORE_REPLACEABLES)
            && !state.is(BlockTags.HEIGHT_SPECIFIC_ORE_REPLACEABLES) && !state.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES);
    }

    private static boolean rubble(BlockState state) {
        return !state.is(BlockTags.BASE_STONE_OVERWORLD) && !state.is(BlockTags.STONE_ORE_REPLACEABLES)
            && !state.is(BlockTags.HEIGHT_SPECIFIC_ORE_REPLACEABLES) && !state.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES);
    }

    private static WaterfallStrata.Column sampleStrata(MountainWaterfalls.Site site, TerrainEngine terrain,
                                                       int wx, int wz, boolean waterWindTraces) {
        return waterWindTraces
            ? WaterfallStrata.sample(site, terrain, wx, wz)
            : WaterfallStrata.sample(site, wx, wz);
    }

    private static BlockState stratum(WaterfallStrata.Column column, int y, BlockState original) {
        // MC 26.3 OreFeatures uses height-specific hosts (tuff) as stone above
        // Y=8. Below that, or in deepslate, never infer an equivalent host.
        if (y <= 8 || original.is(Blocks.DEEPSLATE)) return original;
        WaterfallStrata.Rock rock = column.at(y);
        if (original == Palette.COBBLESTONE || original == Palette.MOSSY_COBBLE) {
            return rock == WaterfallStrata.Rock.MOSSY_COBBLE ? Palette.MOSSY_COBBLE : Palette.COBBLESTONE;
        }
        return switch (rock) {
            case STONE -> Palette.STONE;
            case ANDESITE -> Palette.ANDESITE;
            case TUFF, COBBLESTONE, MOSSY_COBBLE -> Palette.TUFF;
        };
    }

    private static BlockState rockBlock(long h, int y, boolean mossy) {
        long mix = h ^ (y * 0x9e3779b97f4a7c15L);
        if (mossy && (mix & 3L) == 0L) return Palette.MOSSY_COBBLE;
        return switch ((int) (mix & 3L)) {
            case 1 -> Palette.ANDESITE;
            case 2 -> (mix & 8L) == 0L ? Palette.COBBLESTONE : Palette.TUFF;
            default -> Palette.STONE;
        };
    }

    private static BlockState harmonizedBasinBed(TerrainEngine terrain, TerrainEngine.Column column,
                                                 int wx, int bedY, int wz, long h,
                                                 AlpineShallows.Sediment sediment,
                                                 boolean waterWindTraces, boolean nearMargin) {
        if (waterWindTraces && nearMargin && sediment == AlpineShallows.Sediment.NATURAL && (h & 3L) == 0L) {
            RockStrata.Contact contact = terrain.rockContactAt(wx, bedY, wz, column);
            if (contact.inLens()) {
                return contact.darkAccent() ? Palette.TUFF : Palette.ANDESITE;
            }
            return switch (terrain.rock(wx, bedY, wz, column)) {
                case TUFF, DEEPSLATE -> Palette.TUFF;
                case ANDESITE, GRANITE, DIORITE -> Palette.ANDESITE;
                default -> Palette.MOSSY_COBBLE;
            };
        }
        return basinBed(h, sediment);
    }

    private static BlockState basinBed(long h, AlpineShallows.Sediment sediment) {
        return switch (sediment) {
            case NATURAL -> bedBlock(h);
            case MOSSY_COBBLE -> Palette.MOSSY_COBBLE;
            case ANDESITE -> Palette.ANDESITE;
            case TUFF -> Palette.TUFF;
            case CLAY -> Blocks.CLAY.defaultBlockState();
            case GLACIAL_SILT -> (h & 3L) == 0L
                ? Blocks.CALCITE.defaultBlockState()
                : ((h & 3L) == 1L ? Blocks.CLAY.defaultBlockState() : Palette.ANDESITE);
        };
    }

    private static BlockState bedBlock(long h) {
        return switch ((int) (h & 3L)) {
            case 0 -> Palette.GRAVEL;
            case 1 -> Palette.MOSSY_COBBLE;
            case 2 -> Palette.SAND;
            default -> Palette.ANDESITE;
        };
    }
}
