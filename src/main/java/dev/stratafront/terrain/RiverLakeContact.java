package dev.stratafront.terrain;

final class RiverLakeContact {
    private RiverLakeContact() {
    }

    static LakeBasins.Sample resolve(LakeBasins.Sample basin, Drainage.Channel channel, double raw) {
        return resolve(basin, channel, raw, false);
    }

    static LakeBasins.Sample resolve(LakeBasins.Sample basin, Drainage.Channel channel, double raw, boolean smoothTransitions) {
        return resolve(basin, channel, raw, smoothTransitions, false);
    }

    static LakeBasins.Sample resolve(
        LakeBasins.Sample basin, Drainage.Channel channel, double raw, boolean smoothTransitions, boolean v3Contact
    ) {
        if (!(basin.influence() <= 0.0)
            && !(basin.bed() >= raw)
            && !(channel.influence() <= 0.0)
            && Double.isFinite(channel.water())) {
            if (!smoothTransitions && channel.waterfallDrop() > 0) {
                return basin;
            }
            if (smoothTransitions && channel.waterfallDrop() > 0 && channel.wet()) {
                return basin;
            }
            double head = Math.floor(channel.water() + 1.0E-8);
            if (basin.interior()
                && channel.wet()
                && channel.span() >= 5.0
                && channel.caveCeiling() >= 1.5
                && channel.caveDepth() > 0.0) {
                double roofTop = head + Math.floor(channel.caveCeiling());
                if (basin.bed() >= Math.max(basin.waterLevel(), head)) {
                    // v3: never raise a thin earthen crescent wall on top of a dry lake skirt over a buried river;
                    // TerrainEngine caps carvedVault below (surface - roofMargin) so the skirt remains smooth.
                    if (!v3Contact) {
                        double roofFloor = roofTop + 7.0;
                        double safeFloor = Math.min(raw - channel.carve(), roofFloor);
                        if (safeFloor > basin.bed()) {
                            return withProtectedBed(basin, safeFloor);
                        }
                    }
                } else if (basin.bed() < basin.waterLevel()
                    && (!v3Contact || head <= basin.waterLevel() - 8.0)) {
                    double required = smoothTransitions ? roofTop + 4.5 : roofTop + 5.0;
                    if (required > basin.bed()) {
                        // Protect submerged lake floor from breaching into an underlying river tunnel vault
                        // without needlessly shallowing deep basins below a navigable clearance.
                        double maxLift = smoothTransitions ? basin.waterLevel() - 2.0 : basin.waterLevel() - 1.5;
                        double safeFloor = Math.min(maxLift, Math.min(raw - channel.carve(), roofTop + (smoothTransitions ? 4.5 : 5.5)));
                        if (v3Contact) {
                            double latFade = 1.0 - TerrainNoise.smoother(0.72, 1.05, channel.distance());
                            safeFloor = TerrainNoise.lerp(basin.bed(), safeFloor, latFade);
                        }
                        if (safeFloor > basin.bed()) {
                            return withProtectedBed(basin, safeFloor);
                        }
                    }
                }
            }

            double span = channel.span();
            boolean thin = span > 0.0 && span <= 1.5;
            double bankDistance = thin ? (channel.distance() - 1.0) * span * 0.5 : channel.distance();
            int minDiff = smoothTransitions ? 1 : 3;
            if (!basin.interior()
                && head >= basin.waterLevel() + minDiff
                && basin.bed() < head) {
                double riverSurface = raw - channel.carve();
                // Protect both the dry containment berm (keeping R10 leak-free) AND the shallow wetted
                // river bank inside the lake's outer skirt so the bed follows the natural river slope
                // instead of dropping vertically straight down to the lower lake floor.
                double guarded = Math.min(raw, Math.min(riverSurface, head + 0.35));
                double drop = guarded - basin.bed();
                if (drop > 0.0) {
                    double protectionStart = thin ? 1.1 : 1.07;
                    double targetRun = thin
                        ? Math.max(0.1, Math.min(36.0, drop * 2.4))
                        : Math.max(0.28, Math.min(3.5, drop / Math.max(4.5, span * 0.38)));
                    double protectionEnd = protectionStart + targetRun;
                    if (bankDistance < protectionEnd) {
                        double distFade = 1.0 - TerrainNoise.smoother(protectionStart, protectionEnd, bankDistance);
                        double valleyFade;
                        if (smoothTransitions) {
                            valleyFade = TerrainNoise.smoother(0.0, 0.72, channel.influence());
                        } else {
                            double outerBlend = TerrainNoise.smoother(protectionStart, protectionStart + 0.15, bankDistance);
                            valleyFade = TerrainNoise.smoother(0.0, 0.72, channel.influence())
                                * TerrainNoise.lerp(1.0, 1.0 - basin.interiorBlend(), outerBlend);
                        }
                        double protection = distFade * valleyFade;
                        return withProtectedBed(basin, basin.bed() + drop * protection);
                    }
                }
                return basin;
            }
            if (smoothTransitions && basin.waterLevel() > head && channel.wet() && basin.bed() < head) {
                // Lake outlet ramp: smooth the submerged bed exiting a higher lake into a lower river
                // instead of leaving an abrupt vertical water wall at the shore boundary.
                double outletLip = Math.max(basin.bed(), head - Math.max(1.25, Math.min(3.5, Math.abs(channel.bedOffset()))));
                double blend = basin.interior()
                    ? 1.0 - TerrainNoise.smoother(0.0, 0.18, basin.interiorBlend())
                    : TerrainNoise.smoother(0.0, 0.65, channel.influence());
                if (blend > 0.0) {
                    double smoothed = TerrainNoise.lerp(basin.bed(), outletLip, blend);
                    if (smoothed > basin.bed()) {
                        return withProtectedBed(basin, smoothed);
                    }
                }
            }
            return basin;
        } else {
            return basin;
        }
    }

    private static LakeBasins.Sample withProtectedBed(LakeBasins.Sample basin, double bed) {
        double shore = Math.min(basin.shoreline(), basin.influence() * (1.0 - TerrainNoise.smooth(1.1, 4.1, Math.abs(basin.waterLevel() - bed))));
        double flora = basin.shoreline() > 0.0 ? basin.flora() * shore / basin.shoreline() : 0.0;
        return new LakeBasins.Sample(basin.influence(), basin.waterLevel(), bed, shore, flora, basin.interior(), basin.interiorBlend());
    }
}
