#!/usr/bin/env bash
# Runs k6 load tests against the Docker app + Postgres and checks invariants after each run.
# Usage: perf/run.sh [scenario ...]   (default: transfers_uniform transfers_hot mixed retries max_rps)
# Env vars: RATE DURATION ACCOUNTS DB_POOL_SIZE VIRTUAL_THREADS MAX_RPS_EXEC SEARCH_PRECISION ...
set -euo pipefail
cd "$(dirname "$0")/.."

SCENARIOS=("$@")
if [ ${#SCENARIOS[@]} -eq 0 ]; then
  SCENARIOS=(transfers_uniform transfers_hot mixed retries max_rps)
fi
KEEP_STACK="${KEEP_STACK:-false}"
PSQL=(docker compose exec -T postgres psql -U ledger -d ledger -v ON_ERROR_STOP=1 -tA -F ' ')

cleanup() {
  rm -f perf/results/.seed_ids.json perf/results/.probe.json
  if [ "$KEEP_STACK" != "true" ]; then
    docker compose --profile perf down -v >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

reset_db() {
  "${PSQL[@]}" -c "TRUNCATE entries, transactions; DELETE FROM accounts WHERE NOT allow_negative;" >/dev/null
}

check_invariants() {
  local label="$1"
  echo "--- invariants after $label ---"
  local out
  out=$("${PSQL[@]}" -f - < perf/invariants.sql)
  echo "$out"
  if echo "$out" | awk '$2 != 0 { bad = 1 } END { exit bad }'; then
    echo "invariants OK"
    return 0
  else
    echo "INVARIANT VIOLATION after $label"
    return 1
  fi
}

run_max_rps_search() {
  local exec_fn="${MAX_RPS_EXEC:-uniform}"
  local start_rate="${SEARCH_START_RATE:-500}"
  local max_rate="${SEARCH_MAX_RATE:-16000}"
  local precision="${SEARCH_PRECISION:-100}"
  local probe_dur="${PROBE_DURATION:-8s}"
  local p99_limit="${MAX_RPS_P99_MS:-200}"

  SCENARIO=seed docker compose --profile perf run --rm k6
  "${PSQL[@]}" -c "SELECT json_build_object('ids', COALESCE(json_agg(id), '[]'::json)) FROM accounts WHERE NOT allow_negative;" > perf/results/.seed_ids.json

  echo "finding max sustainable RPS (exec=$exec_fn, probe=$probe_dur, p99<=${p99_limit}ms, precision=${precision}/s)"
  printf "%-10s %-10s %-10s %-8s %-8s %-8s %-10s\n" "phase" "offered" "achieved" "med(ms)" "p95(ms)" "p99(ms)" "status"

  python3 - "$exec_fn" "$start_rate" "$max_rate" "$precision" "$probe_dur" "$p99_limit" <<'PY'
import json, os, subprocess, sys, time

exec_fn = sys.argv[1]
start_rate = int(sys.argv[2])
max_rate = int(sys.argv[3])
precision = int(sys.argv[4])
probe_dur = sys.argv[5]
p99_limit = float(sys.argv[6])

probes = []

def run_probe(phase, rate):
    env = os.environ.copy()
    env.update({
        "SCENARIO": "probe",
        "PROBE_EXEC": exec_fn,
        "RATE": str(rate),
        "DURATION": probe_dur,
    })
    subprocess.run(
        ["docker", "compose", "--profile", "perf", "run", "--rm", "k6"],
        env=env,
        check=True,
        stdout=subprocess.DEVNULL,
    )
    data = json.load(open("perf/results/.probe.json"))
    m = data["metrics"] or {"rps": 0.0, "avg": 0.0, "med": 0.0, "p95": 0.0, "p99": 9999.0, "max": 9999.0, "count": 0}
    stable = (
        data["wrong"] == 0
        and data["failedRate"] < 0.01
        and m["p99"] <= p99_limit
        and m["rps"] >= rate * 0.95
    )
    entry = {
        "phase": phase,
        "offered": rate,
        "rps": m["rps"],
        "avg": m["avg"],
        "med": m["med"],
        "p95": m["p95"],
        "p99": m["p99"],
        "max": m["max"],
        "dropped": data["dropped"],
        "wrong": data["wrong"],
        "stable": stable,
    }
    probes.append(entry)
    status = "stable" if stable else "saturated"
    print(f"{phase:<10} {rate:<10} {m['rps']:<10.1f} {m['med']:<8.1f} {m['p95']:<8.1f} {m['p99']:<8.1f} {status:<10}", flush=True)
    if not stable:
        time.sleep(1.0)
    return entry

low = 0
high = None
best = None
rate = start_rate

while rate <= max_rate:
    res = run_probe("bracket", rate)
    if res["stable"]:
        low = rate
        best = res
        if rate == max_rate:
            break
        rate = min(max_rate, rate * 2)
    else:
        high = rate
        break

if high is not None:
    while (high - low) > precision:
        mid = ((low + high) // 2 // 50) * 50
        if mid <= low:
            mid = (low + high) // 2
        res = run_probe("bsearch", mid)
        if res["stable"]:
            low = mid
            best = res
        else:
            high = mid

summary = {
    "scenario": "max_rps",
    "exec": exec_fn,
    "probeDuration": probe_dur,
    "p99LimitMs": p99_limit,
    "precisionRps": precision,
    "maxStableOfferedRps": best["offered"] if best else 0,
    "best": best,
    "probes": probes,
}
out_name = "max_rps.json" if exec_fn == "uniform" else f"max_rps_{exec_fn}.json"
with open(f"perf/results/{out_name}", "w") as f:
    json.dump(summary, f, indent=2)

if best:
    print(f"\nmax sustainable rate ({exec_fn}): {best['offered']}/s offered ({best['rps']}/s achieved, p95={best['p95']} ms, p99={best['p99']} ms)")
else:
    print(f"\nno stable rate found at or above {start_rate}/s", file=sys.stderr)
    sys.exit(1)
PY
}

docker compose --profile perf up -d --build postgres app
echo -n "waiting for app"
for _ in $(seq 1 90); do
  if curl -fs http://localhost:8080/actuator/health >/dev/null 2>&1; then echo " up"; break; fi
  echo -n "."; sleep 2
done
curl -fs http://localhost:8080/actuator/health >/dev/null

mkdir -p perf/results
status=0
for scenario in "${SCENARIOS[@]}"; do
  echo; echo "=== $scenario ==="
  reset_db
  if [ "$scenario" = "max_rps" ]; then
    if ! run_max_rps_search; then
      echo "max_rps search failed"; status=1
    fi
  else
    if ! SCENARIO="$scenario" docker compose --profile perf run --rm k6; then
      echo "k6 reported failed thresholds for $scenario"; status=1
    fi
  fi
  if ! check_invariants "$scenario"; then
    status=1
  fi
done
exit $status
