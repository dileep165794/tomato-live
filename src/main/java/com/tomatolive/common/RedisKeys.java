package com.tomatolive.common;

import java.util.UUID;

public final class RedisKeys {
    public static final String RIDERS_GEO = "riders:geo";
    public static final String RIDERS_HEARTBEAT = "riders:heartbeat";
    public static final String DISPATCH_QUEUE = "dispatch:queue";
    public static final String DISPATCH_RETRY = "dispatch:retry";
    public static final String DISPATCH_WAITING = "dispatch:waiting";
    public static final String DISPATCH_ATTEMPTS = "dispatch:attempts";
    public static final String TRACK_PREFIX = "order:track:";

    private RedisKeys() {}

    public static String riderPos(Object riderId) { return "rider:pos:" + riderId; }
    public static String riderOrders(Object riderId) { return "rider:orders:" + riderId; }
    public static String orderMeta(UUID orderId) { return "order:meta:" + orderId; }
    public static String track(UUID orderId) { return TRACK_PREFIX + orderId; }
}
