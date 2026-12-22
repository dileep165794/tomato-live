# Tomato Live backend

Order dispatch, rider location ingestion and live tracking. Java 21, Spring Boot 3.3, PostgreSQL 16, Redis 7.

## Architecture

```
  Customer / Restaurant / Rider apps          Payment provider
        |  REST + JWT        ^ SSE                  | signed webhook
        v                    |                      v
 +----------------------------------------------------------------+
 |                    tomato-live (one jar)                       |
 |  auth | orders | payments | locations | tracking | support     |
 |                                                                |
 |  dispatch workers <- dispatch:queue     sweepers: offers (1s), |
 |                      dispatch:retry     retries, offline (5s), |
 |                                         reconcile (15s)        |
 +--------------+-------------------------------+-----------------+
                |                               |
        +-------v--------+            +---------v------------------+
        | PostgreSQL     |            | Redis                      |
        | users, orders, |            | riders:geo, heartbeat, pos |
        | offers, events |            | queue, retry, rate limits  |
        | webhooks       |            | pub/sub order:track:<id>   |
        +----------------+            +----------------------------+
```

## Setup

```bash
cp .env.example .env      # then fill in the values
docker compose up --build
```

## Test logins

`POST /api/auth/login` with `{"username": "...", "password": "<DEMO_PASSWORD>"}` returns `id`, `role` and `token`.

| Username | Role |
|---|---|
| `demo-customer` | customer |
| `demo-restaurant` | restaurant |
| `demo-rider` | rider |

## Feature status

| Item | Status |
|---|---|
| M1 auth and roles, M2 state machine, M3 locations, M4 dispatch, M5 tracking, M6 payments | Working locally |
| M7 AI support | Rule-based answers work. The model tool-calling path has only been tested against a stub |
| G1 race tests, G2 simulator | Working |
| Bonus: rate limiting, batching | Working locally. Batching uses distance between stops, not road routes |
| Bonus: surge-aware assignment | Unit tested only |
| Live deployment | Not done yet |

## AI usage log

| Date | Tool | What it did |
|---|---|---|
| 2026-12-21 | Claude, Claude Code | Wrote the backend, tests, simulator and documents; fixed a port clash and a simulator crash; added batching, surge-aware assignment, admin and demo logins |
| 2026-12-22 | Claude Code | Compared the code with the brief and fixed gaps; created the git repo and pushed it; guided the Railway deployment and fixed what it exposed (Redis password, proxy headers so redirects stay on HTTPS, JVM memory limits) |
| 2026-12-22 | Claude Code | Wrote hostile-input, chaos and database-invariant scripts, ran them locally and on the live link, and fixed the 9 bugs they found (idle retry storm, two-clock offer expiry, per-customer idempotency keys, inflated surge demand, 500s on null items, half-given coordinates and polar test locations, wrong status in model answers); tests grew from 10 to 34 |
| 2026-12-22 | Claude Code | Made the model call safe: per-request and overall time limits, limited Gemini thinking, a `fallback_reason` code, and a stub-server test |
| runtime | Gemini (`gemini-3.5-flash-lite`) | Not a development tool: writes the customer-support answer from tool results when `LLM_API_KEY` is set; otherwise, or on any failure, a rule-based answer is used |

The hosting account, the secrets and the Gemini key were set up by the author in Railway and Google AI Studio; none of them is in the repository.

## Run

```bash
docker compose up --build          # API on :8080, Swagger UI at http://localhost:8080/docs
```

Tests (need the two data services; JDK 21 and Maven):

```bash
docker compose up -d postgres redis
mvn test
python3 scripts/simulate.py        # needs the app running: 200 orders, 100 moving riders (the G2 script)
python3 scripts/simulate.py --orders 300 --riders 100 --duration 120 --base-url https://<your-host>   # grader size
```

The simulator exits non-zero on any double assignment or rider over capacity. On 22 Dec 2026 the 300-order run against
the live deployment delivered 300/300 with 0 double assignments, 0 capacity violations and 0 request errors.

## curl examples

```bash
B=http://localhost:8080
curl -s $B/api/eval/actors -H 'Content-Type: application/json' -d \
 '{"riders":5,"restaurants":2,"customers":3,"near":{"lat":28.5355,"lng":77.3910},"rider_capacity":2}'
# export CT, RT, DT (customer, restaurant, rider tokens), REST_ID and RIDER_ID from the response

curl -s $B/api/orders -H "Authorization: Bearer $CT" -H 'Idempotency-Key: demo-1' \
 -H 'Content-Type: application/json' -d "{\"restaurant_id\":\"$REST_ID\",\"total\":250.00}"
export ORDER_ID=...

BODY="{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"$ORDER_ID\",\"amount\":250.00}}"
T=$(date +%s)
SIG=$(printf '%s.%s' "$T" "$BODY" | openssl dgst -sha256 -hmac whsec_aiopen_r2_test | awk '{print $NF}')
curl -s $B/api/payments/webhook -H "X-Signature: t=$T,v1=$SIG" -H 'Content-Type: application/json' -d "$BODY"

curl -s $B/api/orders/$ORDER_ID/status -H "Authorization: Bearer $RT" -H 'Content-Type: application/json' -d '{"status":"ACCEPTED"}'
curl -s $B/api/orders/$ORDER_ID/status -H "Authorization: Bearer $RT" -H 'Content-Type: application/json' -d '{"status":"READY"}'

# riders drop out after 60s without a location ping
curl -s $B/api/riders/$RIDER_ID/location -H "Authorization: Bearer $DT" -H 'Content-Type: application/json' -d '{"lat":28.5355,"lng":77.3910}'
curl -s $B/api/riders/$RIDER_ID/offers -H "Authorization: Bearer $DT"
curl -s -X POST $B/api/riders/$RIDER_ID/offers/$OFFER_ID/accept -H "Authorization: Bearer $DT"

curl -s $B/api/support/ask -H "Authorization: Bearer $CT" -H 'Content-Type: application/json' \
 -d "{\"order_id\":\"$ORDER_ID\",\"question\":\"Where is my order and why is it late?\"}"
curl -s $B/api/metrics/dispatch
```

The offer goes to the nearest eligible rider, so use that rider's id and token.

## SSE tracking

```bash
curl -N "$B/api/orders/$ORDER_ID/track?token=$CT"
```

The first event is `snapshot`, then `STATUS_UPDATE`, `RIDER_ASSIGNED` and `LOCATION_UPDATE`. A `: keepalive`
comment is sent every 15s of silence. The stream closes on DELIVERED or CANCELLED. A client that reconnects
gets a fresh snapshot.

## Engineering answers

### 1. How is double assignment prevented?

Accept is one PostgreSQL transaction. It first locks the order row (`SELECT ... FOR UPDATE`), then runs
conditional updates, each of which must change one row or everything rolls back:

1. offer `PENDING` and unexpired -> `ACCEPTED`
2. order `rider_id IS NULL AND status='READY'` -> set rider
3. rider `active_order_count < capacity` -> increment
4. cancel the order's other pending offers

The order lock serialises competing riders. Without it two transactions can each hold their own offer row and
deadlock in step 4. All writers lock in the order order -> offer -> rider. The `CHECK` constraint on
`active_order_count` is a last line of defence. Redis is only updated after commit.

### 2. What happens to an accept after the timeout?

It gets 409 `OFFER_EXPIRED_OR_INVALID`. The accept compares `expires_at` with the current time itself (read after the order lock is taken, on the same clock that wrote `expires_at`), so it
does not matter whether the 1s sweeper has run yet, or how long the request waited for a lock. The sweeper marks
the offer `EXPIRED`, records `OFFER_EXPIRED` and re-queues the order; that rider is not offered it again.

### 3. How do location writes scale?

A ping is one pipelined Redis round trip (`GEOADD`, `ZADD`, `HSET`) with no database access; ETA broadcast
reads cached order data from Redis. The app is stateless for this path, so add instances behind a load balancer.
50,000 orders/day is modest, but ping volume grows with the fleet: 5,000 riders every 5s is 1,000 pings/s.
Beyond one Redis, shard by city (one `riders:geo` per city), since a single GEO key cannot be split across a
Redis Cluster.

## Decisions where the spec is silent

| Topic | Choice |
|---|---|
| Order create body | `restaurant_id` (required), `total` or priced `items`, optional `customer_id` (admin), `pickup_lat/lng`, `dropoff_lat/lng`. Points default to the restaurant's and customer's location. |
| New order status code | 201; a repeated Idempotency-Key returns 200. The key is scoped to the customer, so another customer reusing the same key gets their own order. |
| Who may cancel | Owning customer, owning restaurant, admin. |
| Payment amount differs from total | Order is still marked PAID as specified; the mismatch is logged and stored in `order_events`. |
| DB timestamps | `TIMESTAMPTZ`, so expiry comparisons do not depend on session time zone. |
| Dispatch search | 20 nearest per radius; if all 20 are ineligible it looks further so the order is not starved. |
| Batching | A rider gets a second order only if nothing is picked up, pickups are within 1.5 km and dropoffs within 3 km. Checked when offering and again on accept (409 `BATCH_NOT_COMPATIBLE`). |
| Surge-aware assignment | When waiting orders outnumber online riders, a rider who can batch the order is preferred over a nearer idle one. |
| Orders nobody can take | Retried after 2s, 2s, 4s, 4s, 8s, 8s, 15s, 15s, then every 30s. After 120 minutes (`app.dispatch.max-wait-minutes`) the order is left alone and gets a `DISPATCH_ABANDONED` event. |
| Offers and capacity | An offer does not reserve capacity: the accept is the guard. Under a rider shortage this causes extra refused offers (wasted work, not wrong results). |
| Memory | The container runs a 400 MB heap by default (`JAVA_OPTS`), about 450 MB in total at rest. |
| Rider cannot take an offer | An accept refused for capacity or route releases the offer at once, and the order goes to another rider. |
| Admin token | Set `ADMIN_SECRET` (16+ characters), then `POST /api/auth/admin-token` with header `X-Admin-Secret`. Disabled when unset. |
| `/api/metrics/dispatch` | Public, aggregate numbers only. |
| Rate limits | 3000/min per user (IP if anonymous), set by `RATE_LIMIT_PER_MINUTE`; location and webhook 1200/min. |
| LLM | Provider chosen by key prefix (`sk-ant-` Anthropic, `sk-` OpenAI, otherwise Gemini). Override the model with `LLM_MODEL`. Gemini is asked for `low` thinking (`LLM_THINKING_LEVEL`, blank to turn off; retried without it if the API rejects the setting). Each call waits at most `LLM_TIMEOUT_SECONDS` (15) and the whole answer at most `LLM_DEADLINE_SECONDS` (22). Any failure falls back to the deterministic answer, and the response then carries a short `fallback_reason` (`not_configured`, `timeout`, `http_429`, `network`, `no_tool_call`, `contradicts_status`...) with no key or upstream text. |

## Before production

Set `ENABLE_EVAL_HOOKS=false` (it mints tokens without authentication), set `JWT_SECRET`, and replace
`PAYMENT_WEBHOOK_SECRET` and the database password.
