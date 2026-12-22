# Architecture

One Spring Boot application with separate modules, PostgreSQL for anything that must be correct, and Redis for
anything that changes every few seconds.

## Diagram

```mermaid
flowchart LR
    C[Customer, restaurant, rider apps] -->|REST and JWT| API
    P[Payment provider] -->|signed webhook| API
    subgraph App[tomato-live]
        API[HTTP API]
        W[Dispatch workers]
        S[Sweepers: offer expiry, retries, offline riders]
        SSE[SSE gateway]
    end
    API -->|transactions| DB[(PostgreSQL)]
    API -->|locations, queue| R[(Redis)]
    R -->|dispatch queue| W
    W --> DB
    S --> DB
    S --> R
    R -->|pub/sub| SSE
    SSE -->|status, location, ETA| C
```

## How an order gets a rider

1. The restaurant marks the order READY. After the commit, its id goes on a Redis queue.
2. A worker locks the order, finds the nearest eligible rider (5, then 10, then 15 km) and creates a 30 second offer.
3. The rider accepts. One transaction locks the order, checks the offer, assigns the rider and increments their load.
4. If the offer expires, or the rider is full or off route, the order goes back on the queue.

## Data model

```mermaid
erDiagram
    users ||--o{ orders : "places, cooks, delivers"
    orders ||--o{ dispatch_offers : has
    users ||--o{ dispatch_offers : receives
    orders ||--o{ order_events : logs
```

| Table | Holds | Guard |
|---|---|---|
| `users` | role, position, capacity, active order count | check: count between 0 and capacity |
| `orders` | status, payment status, rider, stops, timestamps | unique idempotency key |
| `dispatch_offers` | order, rider, status, expiry | accept updates only a PENDING, unexpired row |
| `order_events` | audit trail | used by AI support |
| `processed_webhooks` | event ids | primary key rejects replays |

Redis keys: `riders:geo` (positions), `riders:heartbeat` (offline after 60s), the dispatch queue and retry set,
and `order:track:<id>` channels.

## Trade-offs

| Choice | Why | Cost |
|---|---|---|
| Row locks in PostgreSQL, not a Redis lock | Assignment and load change in one transaction | Accepts for one order run one at a time |
| Locations only in Redis | A ping never touches the database | Positions are lost if Redis restarts, until the next ping |
| Redis list as the queue | Simple, no extra service | A crash can lose an entry; a 15s reconciler puts it back |
| SSE, not WebSocket | Updates only flow to the customer | No client-to-server messages on the stream |
| ETA from straight-line distance at 25 km/h | No map service needed | Ignores roads and traffic |
| Batching by pickup and dropoff distance | Predictable and cheap | Not true route planning |
| Offers do not reserve rider capacity | Simple, and the accept stays the single guard | Under a rider shortage many offers are refused and re-made (wasted work, not wrong results) |
| Retry backoff, then give up after 2 hours | Stuck orders cannot keep the system busy forever (measured: 293 to 5 database transactions per second when idle) | An order with no rider for 2 hours is no longer searched for |
| One JVM clock for offer timing | Expiry is written and checked on the same clock, so server skew cannot let a late accept in | Several app instances would rely on synchronised clocks |
| One deployable | Easy to run and explain | Parts cannot be scaled separately |

## Scaling

The location path keeps no state in the app, so instances can be added behind a load balancer (all with the same
`JWT_SECRET`). Beyond one Redis, split rider locations by city.
