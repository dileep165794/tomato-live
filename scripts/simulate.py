#!/usr/bin/env python3
"""Load simulator (standard library only).

Creates actors, places and pays for orders over a time window, moves riders every
5 seconds, accepts offers concurrently and delivers. Exits non-zero if it sees a
double assignment or a capacity violation.

    python3 scripts/simulate.py --base-url http://localhost:8080          # 200 orders, 100 riders
    python3 scripts/simulate.py --orders 300 --riders 100 --duration 120   # the size the graders use
"""
import argparse, hashlib, hmac, json, os, random, sys, threading, time, urllib.error, urllib.request, uuid
from concurrent.futures import ThreadPoolExecutor

SECRET = os.environ.get("PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test")
CENTER = (28.5355, 77.3910)
CAPACITY = 2


def sign(body: bytes, t: int, secret: str = SECRET) -> str:
    mac = hmac.new(secret.encode(), f"{t}.".encode() + body, hashlib.sha256).hexdigest()
    return f"t={t},v1={mac}"


class Sim:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.lock = threading.Lock()
        self.winners = {}          # order_id -> set of rider ids that got a 200 on accept
        self.active = {}           # rider_id -> set of order ids
        self.capacity_violations = []
        self.errors = []
        self.delivered = set()
        self.ready_by = {}         # order_id -> restaurant actor
        self.stop = threading.Event()

    def call(self, method, path, token=None, body=None, headers=None):
        data = body if isinstance(body, bytes) else (json.dumps(body).encode() if body is not None else None)
        request = urllib.request.Request(self.base + path, data=data, method=method)
        request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", "Bearer " + token)
        for name, value in (headers or {}).items():
            request.add_header(name, value)
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return response.status, json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as error:
            try:
                return error.code, json.loads(error.read() or b"{}")
            except ValueError:
                return error.code, {}
        except (urllib.error.URLError, OSError) as error:
            return 0, {"error": {"message": str(error)}}

    def expect(self, result, ok, what):
        status, body = result
        if status not in ok:
            with self.lock:
                self.errors.append(f"{what}: HTTP {status} {body.get('error', {}).get('code', '')}")
            return None
        return body

    def place_order(self, customer, restaurant):
        order = self.expect(self.call("POST", "/api/orders", customer["token"],
                                      {"restaurant_id": restaurant["id"], "total": 250.00},
                                      {"Idempotency-Key": str(uuid.uuid4())}), {200, 201}, "create order")
        if not order:
            return
        order_id = order["id"]
        event = json.dumps({"id": "evt_" + uuid.uuid4().hex, "type": "payment.succeeded",
                            "data": {"order_id": order_id, "amount": 250.00}}).encode()
        if self.expect(self.call("POST", "/api/payments/webhook", body=event,
                                 headers={"X-Signature": sign(event, int(time.time()))}), {200}, "webhook") is None:
            return
        with self.lock:
            self.ready_by[order_id] = restaurant
        for status in ("ACCEPTED", "READY"):
            if self.expect(self.call("POST", f"/api/orders/{order_id}/status", restaurant["token"],
                                     {"status": status}), {200}, status) is None:
                return

    def move(self, rider):
        rider["lat"] += random.uniform(-0.0005, 0.0005)
        rider["lng"] += random.uniform(-0.0005, 0.0005)
        self.expect(self.call("POST", f"/api/riders/{rider['id']}/location", rider["token"],
                              {"lat": rider["lat"], "lng": rider["lng"]}), {200}, "location")

    def accept(self, rider, offer):
        status, body = self.call("POST", f"/api/riders/{rider['id']}/offers/{offer['offer_id']}/accept",
                                 rider["token"])
        if status == 200:
            with self.lock:
                self.winners.setdefault(offer["order_id"], set()).add(rider["id"])
                mine = self.active.setdefault(rider["id"], set())
                mine.add(offer["order_id"])
                if len(mine) > CAPACITY:
                    self.capacity_violations.append((rider["id"], len(mine)))
        elif status != 409:
            with self.lock:
                self.errors.append(f"accept: HTTP {status} {body.get('error', {}).get('code', '')}")

    def rider_loop(self, rider, pool):
        next_move = 0.0
        pickups = {}
        while not self.stop.is_set():
            now = time.time()
            if now >= next_move:
                self.move(rider)
                next_move = now + 5
            body = self.expect(self.call("GET", f"/api/riders/{rider['id']}/offers", rider["token"]), {200}, "offers")
            for offer in (body or {}).get("offers", []):
                # Send some accepts twice at once: at most one may succeed.
                for _ in range(2 if random.random() < 0.2 else 1):
                    pool.submit(self.accept, rider, offer)
            with self.lock:
                mine = list(self.active.get(rider["id"], ()))
            for order_id in mine:
                due = pickups.setdefault(order_id, time.time() + random.uniform(4, 10))
                if time.time() >= due:
                    self.deliver(rider, order_id)
            self.stop.wait(2)

    def deliver(self, rider, order_id):
        path = f"/api/orders/{order_id}/status"
        if self.expect(self.call("POST", path, rider["token"], {"status": "PICKED_UP"}), {200}, "pickup") is None:
            return
        # Free the local slot first: the server frees it during the DELIVERED call.
        with self.lock:
            self.active[rider["id"]].discard(order_id)
        if self.expect(self.call("POST", path, rider["token"], {"status": "DELIVERED"}), {200}, "deliver") is not None:
            with self.lock:
                # Riders also get offers for orders left over from earlier runs; don't count those.
                if order_id in self.ready_by:
                    self.delivered.add(order_id)

    def verify(self):
        """Server-side cross-check of every order's final rider."""
        mismatches = []
        for order_id, riders in self.winners.items():
            restaurant = self.ready_by.get(order_id)
            if restaurant is None:  # another run's order: we have no token to read it
                continue
            body = self.expect(self.call("GET", f"/api/orders/{order_id}", restaurant["token"]), {200}, "verify")
            if body and body.get("rider_id") not in riders:
                mismatches.append(order_id)
        return mismatches


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--orders", type=int, default=200)
    parser.add_argument("--duration", type=int, default=120, help="seconds over which orders are placed")
    parser.add_argument("--riders", type=int, default=100)
    args = parser.parse_args()

    sim = Sim(args.base_url)
    actors = sim.expect(sim.call("POST", "/api/eval/actors", body={
        "riders": args.riders, "restaurants": 10, "customers": 50,
        "near": {"lat": CENTER[0], "lng": CENTER[1]}, "rider_capacity": CAPACITY}), {200}, "eval actors")
    if actors is None:
        sys.exit("Could not create actors: " + "; ".join(sim.errors))
    for rider in actors["riders"]:
        rider["lat"] = CENTER[0] + random.uniform(-0.005, 0.005)
        rider["lng"] = CENTER[1] + random.uniform(-0.005, 0.005)

    accept_pool = ThreadPoolExecutor(max_workers=40)
    order_pool = ThreadPoolExecutor(max_workers=20)
    threads = [threading.Thread(target=sim.rider_loop, args=(r, accept_pool), daemon=True) for r in actors["riders"]]
    for thread in threads:
        thread.start()

    print(f"Placing {args.orders} orders over {args.duration}s with {args.riders} riders...")
    started = time.time()
    for i in range(args.orders):
        order_pool.submit(sim.place_order, random.choice(actors["customers"]), random.choice(actors["restaurants"]))
        time.sleep(max(0, started + (i + 1) * args.duration / args.orders - time.time()))
    order_pool.shutdown(wait=True)

    deadline = time.time() + 90
    while time.time() < deadline and len(sim.delivered) < args.orders:
        time.sleep(2)
    sim.stop.set()
    for thread in threads:
        thread.join(timeout=30)
    accept_pool.shutdown(wait=True)

    mismatches = sim.verify()
    double = {o: r for o, r in sim.winners.items() if len(r) > 1}
    assigned = sum(1 for order_id in sim.winners if order_id in sim.ready_by)
    print(f"assigned={assigned} delivered={len(sim.delivered)}/{args.orders}")
    if len(sim.winners) > assigned:
        print(f"also handled {len(sim.winners) - assigned} orders left over from earlier runs")
    print(f"double_assignments={len(double) + len(mismatches)} capacity_violations={len(sim.capacity_violations)} "
          f"request_errors={len(sim.errors)}")
    for line in sim.errors[:15]:
        print("  ", line)
    if double or mismatches or sim.capacity_violations:
        sys.exit("FAILED: assignment invariants were violated")
    if not assigned:
        sys.exit("FAILED: no order was ever assigned")
    print("PASSED")


if __name__ == "__main__":
    main()
