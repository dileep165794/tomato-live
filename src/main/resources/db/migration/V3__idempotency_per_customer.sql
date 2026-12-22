-- An Idempotency-Key only has to be unique for one customer, so two customers can reuse the same key.
ALTER TABLE orders DROP CONSTRAINT orders_idempotency_key_key;
CREATE UNIQUE INDEX orders_customer_idempotency_key ON orders (customer_id, idempotency_key);
