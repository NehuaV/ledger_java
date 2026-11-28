// k6 load test for the ledger. Pick a scenario with SCENARIO=<name> (see perf/run.sh).
// Uses constant-arrival-rate so slow responses show up in latency and dropped iterations
// instead of slowing the load generator down.
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const SCENARIO = __ENV.SCENARIO || 'transfers_uniform';
const num = (name, dflt) => (__ENV[name] ? Number(__ENV[name]) : dflt);

const ACCOUNTS = num('ACCOUNTS', SCENARIO === 'smoke' ? 50 : 1000);
const RATE = num('RATE', SCENARIO === 'smoke' ? 20 : 200);
const DURATION = __ENV.DURATION || (SCENARIO === 'smoke' ? '30s' : SCENARIO === 'probe' ? '8s' : '60s');
const FUNDING = SCENARIO === 'seed' ? 100000000 : 1000000;
const HOT_ACCOUNTS = 5;
const RUN_ID = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
const PROBE_EXEC = __ENV.PROBE_EXEC || 'uniform'; // uniform | deposits | mixed

let preseededIds = null;
if (SCENARIO === 'probe') {
  preseededIds = JSON.parse(open('/results/.seed_ids.json')).ids;
}

http.setResponseCallback(http.expectedStatuses(200, 201, 409)); // 409 = insufficient funds, a valid business outcome
const wrongResult = new Counter('wrong_result');

function constantRate() {
  return {
    executor: 'constant-arrival-rate',
    rate: RATE,
    timeUnit: '1s',
    duration: DURATION,
    preAllocatedVUs: Math.min(2000, Math.max(50, Math.ceil(RATE / 2))),
    maxVUs: Math.min(3000, Math.max(200, RATE)),
  };
}

const scenarios = {
  seed: { executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'noop' },
  probe: { ...constantRate(), exec: PROBE_EXEC },
  smoke: { ...constantRate(), exec: 'mixed' },
  transfers_uniform: { ...constantRate(), exec: 'uniform' },
  transfers_hot: { ...constantRate(), exec: 'hot' },
  mixed: { ...constantRate(), exec: 'mixed' },
  retries: { ...constantRate(), exec: 'retries' },
};

if (!scenarios[SCENARIO]) {
  throw new Error(`unknown SCENARIO ${SCENARIO}; expected one of ${Object.keys(scenarios).join(', ')}`);
}

const isFixedBenchmark = !['seed', 'probe', 'smoke'].includes(SCENARIO);
const thresholds = {};
if (SCENARIO !== 'seed' && SCENARIO !== 'probe') {
  thresholds.wrong_result = ['count==0'];
  thresholds.http_req_failed = ['rate<0.01'];
} else {
  thresholds.wrong_result = ['count>=0'];
}

const defaultP95Limit = isFixedBenchmark ? 25 : null;
const defaultP99Limit = isFixedBenchmark ? 50 : null;
const p95Limit = __ENV.P95_LIMIT_MS ? Number(__ENV.P95_LIMIT_MS) : defaultP95Limit;
const p99Limit = __ENV.P99_LIMIT_MS ? Number(__ENV.P99_LIMIT_MS) : defaultP99Limit;

for (const op of ['transfer', 'transfer_retry', 'deposit', 'withdraw', 'read']) {
  const limits = ['max>=0'];
  if (p95Limit && (op === 'transfer' || op === 'deposit' || op === 'withdraw')) limits.push(`p(95)<${p95Limit}`);
  if (p99Limit && (op === 'transfer' || op === 'deposit' || op === 'withdraw')) limits.push(`p(99)<${p99Limit}`);
  thresholds[`http_req_duration{op:${op}}`] = limits;
  thresholds[`http_reqs{op:${op}}`] = ['count>=0'];
}

export const options = {
  scenarios: { [SCENARIO]: scenarios[SCENARIO] },
  thresholds,
  setupTimeout: '600s',
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const JSON_HEADERS = { 'Content-Type': 'application/json' };

function post(url, body, key, op) {
  return http.post(`${BASE}${url}`, JSON.stringify(body), {
    headers: { ...JSON_HEADERS, 'Idempotency-Key': key },
    tags: { op, name: url.replace(/[0-9a-f-]{36}/g, '{id}') },
  });
}

export function setup() {
  if (preseededIds) {
    return { ids: preseededIds };
  }
  const ids = [];
  const batchSize = 50;
  for (let start = 0; start < ACCOUNTS; start += batchSize) {
    const n = Math.min(batchSize, ACCOUNTS - start);
    const created = http.batch(
      Array.from({ length: n }, () => ['POST', `${BASE}/accounts`, JSON.stringify({ currency: 'CHF' }), { headers: JSON_HEADERS }]),
    );
    const batchIds = created.map((r) => r.json('id'));
    http.batch(
      batchIds.map((id, i) => [
        'POST',
        `${BASE}/accounts/${id}/deposits`,
        JSON.stringify({ amount: FUNDING, currency: 'CHF' }),
        { headers: { ...JSON_HEADERS, 'Idempotency-Key': `${RUN_ID}-fund-${start + i}` } },
      ]),
    );
    ids.push(...batchIds);
  }
  return { ids };
}

export function noop(data) {
  return data.ids.length;
}

const pick = (arr) => arr[Math.floor(Math.random() * arr.length)];
const amount = () => 1 + Math.floor(Math.random() * 100);
const keyFor = (suffix) => `${RUN_ID}-${exec.scenario.iterationInTest}${suffix || ''}`;

function twoDistinct(ids, firstPool) {
  const from = pick(firstPool || ids);
  let to = pick(ids);
  while (to === from) to = pick(ids);
  return [from, to];
}

function transfer(ids, from, to, key) {
  const res = post('/transfers', { fromAccountId: from, toAccountId: to, amount: amount(), currency: 'CHF' }, key, 'transfer');
  if (!check(res, { 'transfer 200 or 409': (r) => r.status === 200 || r.status === 409 })) wrongResult.add(1);
  return res;
}

export function uniform(data) {
  const [from, to] = twoDistinct(data.ids);
  transfer(data.ids, from, to, keyFor());
}

export function hot(data) {
  const hotPool = data.ids.slice(0, HOT_ACCOUNTS);
  const useHot = Math.random() < 0.8;
  const [from, to] = twoDistinct(data.ids, useHot ? hotPool : data.ids);
  transfer(data.ids, from, to, keyFor());
}

export function deposits(data) {
  const res = post(`/accounts/${pick(data.ids)}/deposits`, { amount: amount(), currency: 'CHF' }, keyFor(), 'deposit');
  if (!check(res, { 'deposit 200': (r) => r.status === 200 })) wrongResult.add(1);
}

export function mixed(data) {
  const roll = Math.random();
  if (roll < 0.6) {
    const [from, to] = twoDistinct(data.ids);
    transfer(data.ids, from, to, keyFor());
  } else if (roll < 0.75) {
    const res = post(`/accounts/${pick(data.ids)}/deposits`, { amount: amount(), currency: 'CHF' }, keyFor(), 'deposit');
    if (!check(res, { 'deposit 200': (r) => r.status === 200 })) wrongResult.add(1);
  } else if (roll < 0.9) {
    const res = post(`/accounts/${pick(data.ids)}/withdrawals`, { amount: amount(), currency: 'CHF' }, keyFor(), 'withdraw');
    if (!check(res, { 'withdraw 200 or 409': (r) => r.status === 200 || r.status === 409 })) wrongResult.add(1);
  } else {
    const res = http.get(`${BASE}/accounts/${pick(data.ids)}`, { tags: { op: 'read', name: '/accounts/{id}' } });
    if (!check(res, { 'read 200': (r) => r.status === 200 })) wrongResult.add(1);
  }
}

export function retries(data) {
  const [from, to] = twoDistinct(data.ids);
  const key = keyFor();
  const body = { fromAccountId: from, toAccountId: to, amount: amount(), currency: 'CHF' };
  const first = post('/transfers', body, key, 'transfer');
  if (!check(first, { 'transfer 200 or 409': (r) => r.status === 200 || r.status === 409 })) wrongResult.add(1);
  if (first.status === 200 && Math.random() < 0.2) {
    const again = post('/transfers', body, key, 'transfer_retry');
    const same = again.status === 200 && again.body === first.body && again.headers['Idempotent-Replayed'] === 'true';
    if (!check(again, { 'retry replays identical response': () => same })) wrongResult.add(1);
  }
}

function row(label, m, count, seconds) {
  if (!m || !m.values || !count) return null;
  const v = m.values;
  return {
    label,
    count,
    rps: +(count / seconds).toFixed(1),
    avg: +v.avg.toFixed(1),
    med: +v.med.toFixed(1),
    p95: +v['p(95)'].toFixed(1),
    p99: +v['p(99)'].toFixed(1),
    max: +v.max.toFixed(1),
  };
}

function countOf(data, name) {
  const m = data.metrics[name];
  return m && m.values ? m.values.count : 0;
}

export function handleSummary(data) {
  if (SCENARIO === 'seed') {
    return { stdout: '' };
  }

  const seconds = data.state.testRunDurationMs / 1000;
  const rows = ['transfer', 'transfer_retry', 'deposit', 'withdraw', 'read']
    .map((op) => row(op, data.metrics[`http_req_duration{op:${op}}`], countOf(data, `http_reqs{op:${op}}`), seconds))
    .filter(Boolean);
  const all = row('all', data.metrics.http_req_duration, countOf(data, 'http_reqs'), seconds);
  if (all) rows.push(all);

  const dropped = data.metrics.dropped_iterations ? data.metrics.dropped_iterations.values.count : 0;
  const wrong = data.metrics.wrong_result ? data.metrics.wrong_result.values.count : 0;
  const failedRate = data.metrics.http_req_failed && data.metrics.http_req_failed.values
    ? data.metrics.http_req_failed.values.rate
    : 0;

  if (SCENARIO === 'probe') {
    const primary = rows[0] || all;
    return {
      stdout: '',
      '/results/.probe.json': JSON.stringify({
        offered: RATE,
        duration: DURATION,
        exec: PROBE_EXEC,
        dropped,
        wrong,
        failedRate,
        metrics: primary,
      }),
    };
  }

  const lines = [
    `scenario=${SCENARIO} rate=${RATE}/s duration=${DURATION} accounts=${ACCOUNTS} dropped_iterations=${dropped}`,
    'op              count     rps    avg    med    p95    p99    max   (ms)',
    ...rows.map((r) => `${r.label.padEnd(14)} ${String(r.count).padStart(7)} ${String(r.rps).padStart(7)} ${String(r.avg).padStart(6)} ${String(r.med).padStart(6)} ${String(r.p95).padStart(6)} ${String(r.p99).padStart(6)} ${String(r.max).padStart(6)}`),
  ];
  return {
    stdout: lines.join('\n') + '\n',
    [`/results/${SCENARIO}.json`]: JSON.stringify({ scenario: SCENARIO, rate: RATE, duration: DURATION, accounts: ACCOUNTS, dropped, rows }, null, 2),
  };
}
