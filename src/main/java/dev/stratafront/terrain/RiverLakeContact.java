package dev.stratafront.terrain;

final class RiverLakeContact {
    private RiverLakeContact() {
    }

    static LakeBasins.Sample resolve(LakeBasins.Sample basin, Drainage.Channel channel, double raw) {
        if (!(basin.influence() <= 0.0)
            && !(basin.bed() >= raw)
            && !(channel.influence() <= 0.0)
            && channel.waterfallDrop() <= 0
            && Double.isFinite(channel.water())) {
            double head = Math.floor(channel.water() + 1.0E-8);
            if (basin.interior()
                && channel.wet()
                && channel.span() >= 5.0
                && channel.caveCeiling() >= 1.5
                && channel.caveDepth() > 0.0
                && basin.bed() >= Math.max(basin.waterLevel(), head)) {
                double roofFloor = head + Math.floor(channel.caveCeiling()) + 7.0;
                double safeFloor = Math.min(raw - channel.carve(), roofFloor);
                if (safeFloor > basin.bed()) {
                    return withProtectedBed(basin, safeFloor);
                }
            }

            double span = channel.span();
            boolean thin = span > 0.0 && span <= 1.5;
            double bankDistance = thin ? (channel.distance() - 1.0) * span * 0.5 : channel.distance();
            double protectionEnd = thin ? 1.2 : 1.35;
            if (!basin.interior()
                && !channel.wet()
                && !channel.passageCore()
                && channel.distance() >= 0.78
                && bankDistance < protectionEnd
                && head >= basin.waterLevel() + 3
                && basin.bed() < head
                && raw - channel.carve() >= head) {
                double protection = 1.0 - TerrainNoise.smoother(thin ? 1.1 : 1.07, protectionEnd, bankDistance);
                double guarded = Math.min(raw, head + 0.35);
                return withProtectedBed(basin, basin.bed() + (guarded - basin.bed()) * protection);
            } else {
                return basin;
            }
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
