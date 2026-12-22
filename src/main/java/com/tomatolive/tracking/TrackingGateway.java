package com.tomatolive.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.auth.AuthUser;
import com.tomatolive.common.ApiException;
import com.tomatolive.common.RedisKeys;
import com.tomatolive.orders.Order;
import com.tomatolive.orders.OrderAccess;
import com.tomatolive.orders.OrderRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Fans Redis Pub/Sub messages out to SSE clients. Each client has its own queue and virtual thread,
 * so one slow connection never blocks the Redis listener and writes to an emitter are never concurrent.
 */
@Component
public class TrackingGateway implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(TrackingGateway.class);
    private static final long KEEPALIVE_SECONDS = 15;

    private final OrderRepository orders;
    private final LiveState live;
    private final ObjectMapper mapper;
    private final Map<UUID, Set<Client>> clients = new ConcurrentHashMap<>();

    public TrackingGateway(OrderRepository orders, LiveState live, ObjectMapper mapper) {
        this.orders = orders;
        this.live = live;
        this.mapper = mapper;
    }

    private record Outbound(String type, String json, boolean terminal) {}

    private static final class Client {
        final BlockingQueue<Outbound> queue = new LinkedBlockingQueue<>(500);
        final SseEmitter emitter = new SseEmitter(0L);
        volatile boolean open = true;
        volatile Thread thread;

        void close() {
            open = false;
            Thread t = thread;
            if (t != null) {
                t.interrupt();
            }
        }
    }

    public SseEmitter subscribe(AuthUser user, UUID orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        OrderAccess.requireParticipant(user, order);

        Client client = new Client();
        // Register before reading the snapshot so no update can fall between the two.
        clients.compute(orderId, (id, set) -> {
            Set<Client> result = set == null ? ConcurrentHashMap.newKeySet() : set;
            result.add(client);
            return result;
        });
        client.emitter.onCompletion(client::close);
        client.emitter.onTimeout(client::close);
        client.emitter.onError(e -> client.close());

        Outbound snapshot;
        try {
            Order fresh = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
            Map<String, Object> event = live.event("snapshot", orderId, fresh.getStatus(), fresh.getRiderId(),
                    live.snapshot(fresh));
            snapshot = new Outbound("snapshot", live.json(event), fresh.getStatus().isTerminal());
        } catch (RuntimeException e) {
            remove(orderId, client);
            throw e;
        }
        client.thread = Thread.ofVirtual().name("sse-" + orderId).start(() -> pump(orderId, client, snapshot));
        return client.emitter;
    }

    private void pump(UUID orderId, Client client, Outbound first) {
        try {
            Outbound next = first;
            while (client.open) {
                if (next == null) {
                    client.emitter.send(SseEmitter.event().comment(" keepalive"));
                } else {
                    client.emitter.send(SseEmitter.event().name(next.type()).data(next.json(), MediaType.TEXT_PLAIN));
                    if (next.terminal()) {
                        break;
                    }
                }
                next = client.queue.poll(KEEPALIVE_SECONDS, TimeUnit.SECONDS);
            }
            client.emitter.complete();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalStateException e) {
            log.debug("SSE client for order {} went away: {}", orderId, e.getMessage());
        } finally {
            remove(orderId, client);
        }
    }

    private void remove(UUID orderId, Client client) {
        clients.computeIfPresent(orderId, (id, set) -> {
            set.remove(client);
            return set.isEmpty() ? null : set;
        });
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            UUID orderId = UUID.fromString(channel.substring(RedisKeys.TRACK_PREFIX.length()));
            Set<Client> subscribers = clients.get(orderId);
            if (subscribers == null) {
                return;
            }
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode node = mapper.readTree(json);
            String status = node.path("status").asText();
            Outbound out = new Outbound(node.path("type").asText("message"), json,
                    status.equals("DELIVERED") || status.equals("CANCELLED"));
            for (Client client : subscribers) {
                if (!client.queue.offer(out)) {
                    client.close(); // too far behind; the client reconnects and gets a new snapshot
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Ignoring malformed tracking message: {}", e.getMessage());
        }
    }

    @PreDestroy
    void shutdown() {
        clients.values().forEach(set -> set.forEach(client -> {
            client.close();
            client.emitter.complete();
        }));
    }
}
