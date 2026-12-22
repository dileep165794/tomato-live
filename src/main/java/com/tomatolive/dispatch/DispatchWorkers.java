package com.tomatolive.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Dedicated background threads that consume dispatch:queue. HTTP threads never dispatch. */
@Component
public class DispatchWorkers implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(DispatchWorkers.class);

    private final DispatchQueue queue;
    private final DispatchService service;
    private final int workerCount;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    public DispatchWorkers(DispatchQueue queue, DispatchService service,
                           @Value("${app.dispatch.workers}") int workerCount) {
        this.queue = queue;
        this.service = service;
        this.workerCount = workerCount;
    }

    @Override
    public void start() {
        running = true;
        for (int i = 0; i < workerCount; i++) {
            threads.add(Thread.ofPlatform().name("dispatch-worker-" + i).start(this::consume));
        }
    }

    private void consume() {
        while (running) {
            UUID orderId = null;
            try {
                orderId = queue.take(Duration.ofSeconds(1));
                if (orderId != null) {
                    service.dispatch(orderId);
                }
            } catch (RuntimeException e) {
                if (!running) {
                    return;
                }
                log.error("Dispatch failed for order {}", orderId, e);
                recover(orderId);
            }
        }
    }

    private void recover(UUID orderId) {
        try {
            if (orderId != null) {
                queue.retryLater(orderId);
            }
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        } catch (RuntimeException e) {
            log.warn("Redis unavailable, the reconciler will re-enqueue: {}", e.getMessage());
        }
    }

    @Override
    public void stop() {
        running = false;
        for (Thread thread : threads) {
            try {
                thread.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
