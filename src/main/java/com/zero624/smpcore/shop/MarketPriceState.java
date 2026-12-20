package com.zero624.smpcore.shop;

public record MarketPriceState(
        long currentPrice,
        long previousPrice,
        long cycleVolume,
        boolean specialty
) {
    public long effectivePrice(double specialtyMultiplier) {
        if (!specialty) {
            return currentPrice;
        }
        return Math.max(1L, Math.round(currentPrice * specialtyMultiplier));
    }

    public double changePercent() {
        if (previousPrice <= 0) {
            return 0.0;
        }
        return ((double) (currentPrice - previousPrice) / previousPrice) * 100.0;
    }
}
