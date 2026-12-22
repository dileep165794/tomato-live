CREATE TABLE users (
    id                 UUID PRIMARY KEY,
    role               VARCHAR(20)      NOT NULL CHECK (role IN ('CUSTOMER','RESTAURANT','RIDER','ADMIN')),
    name               VARCHAR(120)     NOT NULL,
    lat                DOUBLE PRECISION,
    lng                DOUBLE PRECISION,
    capacity           INT              NOT NULL DEFAULT 2,
    active_order_count INT              NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CHECK (active_order_count >= 0 AND active_order_count <= capacity)
);

CREATE TABLE orders (
    id              UUID PRIMARY KEY,
    idempotency_key VARCHAR(200)     NOT NULL UNIQUE,
    customer_id     UUID             NOT NULL REFERENCES users(id),
    restaurant_id   UUID             NOT NULL REFERENCES users(id),
    rider_id        UUID             REFERENCES users(id),
    status          VARCHAR(20)      NOT NULL CHECK (status IN ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED')),
    payment_status  VARCHAR(20)      NOT NULL CHECK (payment_status IN ('PENDING','PAID','FAILED')),
    total           NUMERIC(10,2)    NOT NULL CHECK (total >= 0),
    pickup_lat      DOUBLE PRECISION NOT NULL,
    pickup_lng      DOUBLE PRECISION NOT NULL,
    dropoff_lat     DOUBLE PRECISION NOT NULL,
    dropoff_lng     DOUBLE PRECISION NOT NULL,
    items           JSONB            NOT NULL DEFAULT '[]'::jsonb,
    version         BIGINT           NOT NULL DEFAULT 0,
    placed_at       TIMESTAMPTZ      NOT NULL,
    accepted_at     TIMESTAMPTZ,
    ready_at        TIMESTAMPTZ,
    picked_up_at    TIMESTAMPTZ,
    delivered_at    TIMESTAMPTZ,
    cancelled_at    TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ      NOT NULL
);
CREATE INDEX idx_orders_rider_status ON orders (rider_id, status);
CREATE INDEX idx_orders_status ON orders (status);

CREATE TABLE dispatch_offers (
    id         UUID PRIMARY KEY,
    order_id   UUID        NOT NULL REFERENCES orders(id),
    rider_id   UUID        NOT NULL REFERENCES users(id),
    status     VARCHAR(20) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','EXPIRED','REJECTED','CANCELLED')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_offers_rider ON dispatch_offers (rider_id, status, expires_at);
CREATE INDEX idx_offers_order ON dispatch_offers (order_id, status);
CREATE INDEX idx_offers_expiry ON dispatch_offers (expires_at) WHERE status = 'PENDING';

CREATE TABLE processed_webhooks (
    event_id     VARCHAR(200) PRIMARY KEY,
    event_type   VARCHAR(80)  NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE order_events (
    id         BIGSERIAL PRIMARY KEY,
    order_id   UUID        NOT NULL REFERENCES orders(id),
    event_type VARCHAR(60) NOT NULL,
    metadata   JSONB       NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_events_order ON order_events (order_id, id);
