package com.tomatolive.locations;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OfflineSweeper {
    private final RiderLocationStore store;

    public OfflineSweeper(RiderLocationStore store) {
        this.store = store;
    }

    @Scheduled(fixedDelay = 5000)
    void sweep() {
        store.evictOffline();
    }
}
