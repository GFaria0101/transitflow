// Carga de compras com k6: cada iteração é uma compra paga, como no portal e no simulador.
// Taxa constante de chegada (compras por segundo), independente da latência da API.
//
// Variáveis: BASE_URL, KEYCLOAK_URL, RATE (compras/s), DURATION (ex.: 2m), PASSWORD_<USUARIO>,
// PAYMENT_SIMULATOR_SECRET, OUT (arquivo do resumo em JSON).
// Normalmente executado por carga.py, que também confere o estado final no banco.

import http from "k6/http";
import { check, fail } from "k6";
import { Counter, Trend } from "k6/metrics";

const BASE_URL = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/$/, "");
const KEYCLOAK_URL = (__ENV.KEYCLOAK_URL || "http://localhost:8180").replace(/\/$/, "");
const TOKEN_URL = `${KEYCLOAK_URL}/realms/transitflow/protocol/openid-connect/token`;
const RATE = Number(__ENV.RATE || 10);
const DURATION = __ENV.DURATION || "1m";
const PASSENGERS = ["ana", "bruno"];
const CARDS_PER_PASSENGER = 10;

// Fração das compras que repetem o envio (cliente que não recebeu a resposta) e dos pagamentos
// com callback duplicado (provedor que reenvia o evento)
const RETRY_PURCHASE = 0.1;
const DUPLICATE_CALLBACK = 0.05;

const created = new Counter("compras_criadas");
const replayed = new Counter("compras_repetidas");
const confirmed = new Counter("pagamentos_confirmados");
const duplicates = new Counter("callbacks_duplicados");
const purchaseLatency = new Trend("latencia_compra", true);
const callbackLatency = new Trend("latencia_callback", true);

export const options = {
  scenarios: {
    compras: {
      executor: "constant-arrival-rate",
      rate: RATE,
      timeUnit: "1s",
      duration: DURATION,
      preAllocatedVUs: Math.max(10, RATE * 2),
      maxVUs: Math.max(50, RATE * 10),
    },
  },
  thresholds: {
    // Requisições que deviam dar certo; 4xx esperados (como a repetição) não entram aqui
    http_req_failed: ["rate<0.01"],
    checks: ["rate>0.99"],
    latencia_compra: ["p(95)<500"],
    latencia_callback: ["p(95)<500"],
  },
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
};

function token(form) {
  const response = http.post(TOKEN_URL, form, { tags: { name: "token" } });
  if (response.status !== 200) fail(`token: HTTP ${response.status} ${response.body}`);
  return response.json("access_token");
}

function passengerToken(username) {
  const password = __ENV[`PASSWORD_${username.toUpperCase()}`] || __ENV.TRANSITFLOW_DEMO_PASSWORD || `${username}-dev-password`;
  return token({ grant_type: "password", client_id: "transitflow-cli", username, password });
}

function simulatorToken() {
  return token({
    grant_type: "client_credentials",
    client_id: "payment-simulator",
    client_secret: __ENV.PAYMENT_SIMULATOR_SECRET || "payment-simulator-dev-secret",
  });
}

function json(bearer, extra) {
  return { headers: Object.assign({ "Content-Type": "application/json", Authorization: `Bearer ${bearer}` }, extra || {}) };
}

// Cartões emitidos e tokens obtidos uma vez: um passageiro real entra uma vez e compra várias. Pedir
// token a cada VU colocaria o hash de senha do Keycloak dentro da medição.
export function setup() {
  const cards = {};
  const issued = { "payment-simulator": simulatorToken() };
  for (const username of PASSENGERS) {
    const bearer = passengerToken(username);
    issued[username] = bearer;
    cards[username] = [];
    for (let i = 0; i < CARDS_PER_PASSENGER; i++) {
      const response = http.post(`${BASE_URL}/api/v1/me/cards`, null, json(bearer));
      if (response.status !== 201) fail(`cartão: HTTP ${response.status}`);
      cards[username].push(response.json("id"));
    }
  }
  return { cards, tokens: issued, issuedAt: Date.now() };
}

// Tokens valem 5 minutos: em cargas mais longas, cada VU renova os seus antes de expirar
const renewed = {};
function cached(data, key, issue) {
  if (Date.now() - data.issuedAt < 240_000) return data.tokens[key];
  const entry = renewed[key];
  if (!entry || Date.now() - entry.at > 240_000) {
    renewed[key] = { value: issue(), at: Date.now() };
  }
  return renewed[key].value;
}

export default function (data) {
  const username = PASSENGERS[Math.floor(Math.random() * PASSENGERS.length)];
  const cardId = data.cards[username][Math.floor(Math.random() * CARDS_PER_PASSENGER)];
  const productCode = Math.random() < 0.5 ? "SINGLE_TRIP" : "MONTHLY_PASS";
  const passenger = cached(data, username, () => passengerToken(username));
  const key = crypto.randomUUID();
  const body = JSON.stringify({ cardId, productCode });

  const purchase = http.post(`${BASE_URL}/api/v1/purchases`, body, Object.assign(json(passenger, { "Idempotency-Key": key }), { tags: { name: "compra" } }));
  purchaseLatency.add(purchase.timings.duration);
  if (!check(purchase, { "compra criada (201)": (r) => r.status === 201 })) return;
  created.add(1);
  const purchaseId = purchase.json("id");

  if (Math.random() < RETRY_PURCHASE) {
    const again = http.post(`${BASE_URL}/api/v1/purchases`, body, Object.assign(json(passenger, { "Idempotency-Key": key }), { tags: { name: "compra repetida" } }));
    check(again, {
      "repetição devolve a mesma compra": (r) => r.status === 200 && r.json("id") === purchaseId && r.headers["Idempotent-Replayed"] === "true",
    }) && replayed.add(1);
  }

  const simulator = cached(data, "payment-simulator", simulatorToken);
  const event = JSON.stringify({ eventId: crypto.randomUUID(), providerReference: purchase.json("payment.providerReference"), result: "CONFIRMED" });
  const callback = http.post(`${BASE_URL}/api/v1/payment-provider/callbacks`, event, Object.assign(json(simulator), { tags: { name: "callback" } }));
  callbackLatency.add(callback.timings.duration);
  check(callback, { "pagamento aplicado": (r) => r.status === 200 && r.json("outcome") === "APPLIED" }) && confirmed.add(1);

  if (Math.random() < DUPLICATE_CALLBACK) {
    const again = http.post(`${BASE_URL}/api/v1/payment-provider/callbacks`, event, Object.assign(json(simulator), { tags: { name: "callback duplicado" } }));
    check(again, { "callback duplicado sem efeito": (r) => r.status === 200 && r.json("outcome") === "DUPLICATE" }) && duplicates.add(1);
  }
}

export function handleSummary(data) {
  const out = {};
  if (__ENV.OUT) out[__ENV.OUT] = JSON.stringify(data, null, 2);
  out.stdout = textSummary(data);
  return out;
}

function textSummary(data) {
  const m = data.metrics;
  const count = (name) => (m[name] ? m[name].values.count : 0);
  const trend = (name) => {
    const v = m[name] ? m[name].values : {};
    return `med ${fmt(v.med)} · p95 ${fmt(v["p(95)"])} · p99 ${fmt(v["p(99)"])} · máx ${fmt(v.max)}`;
  };
  const failedThresholds = Object.entries(m)
    .filter(([, metric]) => metric.thresholds && Object.values(metric.thresholds).some((t) => !t.ok))
    .map(([name]) => name);
  return [
    "",
    `compras criadas: ${count("compras_criadas")} (repetições absorvidas: ${count("compras_repetidas")})`,
    `pagamentos confirmados: ${count("pagamentos_confirmados")} (callbacks duplicados sem efeito: ${count("callbacks_duplicados")})`,
    `latência da compra: ${trend("latencia_compra")}`,
    `latência do callback: ${trend("latencia_callback")}`,
    `requisições com falha: ${((m.http_req_failed ? m.http_req_failed.values.rate : 0) * 100).toFixed(2)}%`,
    `limites: ${failedThresholds.length ? "ULTRAPASSADOS em " + failedThresholds.join(", ") : "todos respeitados"}`,
    "",
  ].join("\n");
}

function fmt(ms) {
  return ms === undefined ? "-" : `${ms.toFixed(1)} ms`;
}
