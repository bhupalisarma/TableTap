// TableTap load test (k6). Run load/prepare.sh first; it writes logs/k6-fixture.json. Then:
//   k6 run load/tabletap.js                                   # against http://localhost:8080
//   k6 run -e BASE_URL=http://localhost:8080 -e MENU_RATE=50 -e ORDER_RATE=10 -e DURATION=60s load/tabletap.js
//
// Two scenarios run together, each at a fixed arrival rate (requests started per second, whatever the latency):
//   menu    diners read the menu (served from the cache)
//   orders  diners place orders with an idempotency key; each order takes 1 of a dish with limited stock,
//           and 1 in 5 is sent twice with the same key, which must return the same order
// When the run ends, teardown() checks the stock rules against what the app reports: the limited dish never
// goes below zero, and the orders the app counts equal the portions taken. Neither may oversell.
//
// The thresholds are TARGETS (docs/DESIGN.md, "Non-functional targets"), not measurements. Measured results are
// recorded in docs/DESIGN.md only from real runs.
import http from "k6/http";
import { check } from "k6";
import { Counter } from "k6/metrics";

const BASE = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/$/, "");
const FIXTURE = JSON.parse(open(__ENV.FIXTURE || "../logs/k6-fixture.json"));
const DURATION = __ENV.DURATION || "60s";

const placed = new Counter("orders_placed");
const soldOut = new Counter("orders_refused_sold_out");
const replayed = new Counter("orders_replayed_same_key");
const unexpected = new Counter("unexpected_responses");

export const options = {
  scenarios: {
    menu: {
      executor: "constant-arrival-rate", exec: "readMenu",
      rate: Number(__ENV.MENU_RATE || 50), timeUnit: "1s", duration: DURATION,
      preAllocatedVUs: 20, maxVUs: 100,
    },
    orders: {
      executor: "constant-arrival-rate", exec: "placeOrder",
      rate: Number(__ENV.ORDER_RATE || 10), timeUnit: "1s", duration: DURATION,
      preAllocatedVUs: 20, maxVUs: 100,
    },
  },
  thresholds: {
    // Targets
    "http_req_duration{scenario:menu}": ["p(95)<200"],
    "http_req_duration{scenario:orders}": ["p(95)<500"],
    "checks": ["rate==1.0"],
    "unexpected_responses": ["count==0"],
  },
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
};

const diner = () => FIXTURE.dinerTokens[Math.floor(Math.random() * FIXTURE.dinerTokens.length)];
const auth = (token) => ({ Authorization: `Bearer ${token}` });

export function readMenu() {
  const res = http.get(`${BASE}/api/v1/menu`, { headers: auth(diner()), tags: { name: "GET /api/v1/menu" } });
  if (!check(res, { "menu 200": (r) => r.status === 200 })) unexpected.add(1);
}

export function placeOrder() {
  const token = diner();
  const key = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const body = JSON.stringify({ lines: [
    { itemId: FIXTURE.samosaId, quantity: 1 },
    { itemId: FIXTURE.chaiId, quantity: 1 },
  ] });
  const params = {
    headers: { ...auth(token), "Content-Type": "application/json", "Idempotency-Key": key },
    tags: { name: "POST /api/v1/diner/orders" },
  };
  const res = http.post(`${BASE}/api/v1/diner/orders`, body, params);
  if (res.status === 201) {
    placed.add(1);
    if (Math.random() < 0.2) {
      const again = http.post(`${BASE}/api/v1/diner/orders`, body, params);
      replayed.add(1);
      check(again, {
        "same key returns the same order": (r) => r.status < 300 && r.json("id") === res.json("id"),
      }) || unexpected.add(1);
    }
  } else if (res.status === 409 && res.json("error") === "INSUFFICIENT_STOCK") {
    soldOut.add(1);
  } else {
    unexpected.add(1);
    check(res, { "order placed or refused as sold out": () => false });
  }
}

export function teardown() {
  const owner = auth(FIXTURE.ownerToken);
  const item = http.get(`${BASE}/api/v1/menu/items/${FIXTURE.samosaId}`, { headers: owner });
  const counts = http.get(`${BASE}/api/v1/orders/counts`, { headers: owner });
  if (item.status !== 200 || counts.status !== 200) {
    console.error(`teardown could not read the results: item ${item.status}, counts ${counts.status}`);
    unexpected.add(1);
    return;
  }
  const left = item.json("stock");
  const orders = counts.json("total");
  const taken = FIXTURE.limitedStock - left;
  console.log(`limited dish: started ${FIXTURE.limitedStock}, left ${left}; orders in the app: ${orders}`);
  check(null, {
    "stock never below zero": () => left >= 0,
    "orders equal portions taken (no oversell, no lost reservation)": () => orders === taken,
  }) || unexpected.add(1);
}
