package com.tomatolive.dispatch;

public final class SurgeCalculator {
    private SurgeCalculator() {}

    /** Unassigned ready orders per online rider. */
    public static double ratio(long demand, long supply) {
        return Math.round(demand * 100.0 / Math.max(1, supply)) / 100.0;
    }

    /** 1.0 while riders cover demand, then +0.5 per unit of excess ratio, capped at 3.0. */
    public static double multiplier(double ratio) {
        double raw = 1.0 + Math.max(0, ratio - 1.0) * 0.5;
        return Math.round(Math.min(3.0, raw) * 100) / 100.0;
    }
}
