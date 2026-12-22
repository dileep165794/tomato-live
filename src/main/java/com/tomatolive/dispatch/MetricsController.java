package com.tomatolive.dispatch;

import com.tomatolive.locations.RiderLocationStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MetricsController {
    private final DispatchQueue queue;
    private final RiderLocationStore locations;

    public MetricsController(DispatchQueue queue, RiderLocationStore locations) {
        this.queue = queue;
        this.locations = locations;
    }

    public record DispatchMetrics(double surgeMultiplier, long demand, long supply, double demandSupplyRatio,
                                  long queueDepth, long retryDepth) {}

    @GetMapping("/api/metrics/dispatch")
    DispatchMetrics metrics() {
        long demand = queue.waitingCount();
        long supply = locations.onlineCount();
        double ratio = SurgeCalculator.ratio(demand, supply);
        return new DispatchMetrics(SurgeCalculator.multiplier(ratio), demand, supply, ratio,
                queue.queueDepth(), queue.retryDepth());
    }
}
