package com.tomatolive.common;

public final class Geo {
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final double SPEED_KMH = 25.0;

    private Geo() {}

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    public static long travelSeconds(double km) {
        return Math.round(km / SPEED_KMH * 3600);
    }

    /** Redis GEOADD only accepts latitudes inside the Web Mercator range. */
    public static boolean validPosition(double lat, double lng) {
        return lat >= -85.05112878 && lat <= 85.05112878 && lng >= -180 && lng <= 180;
    }
}
