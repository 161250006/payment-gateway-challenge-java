#!/usr/bin/env bash
# Exercise the running gateway and the supplied simulator with synthetic data only.
set -euo pipefail

base_url=${BASE_URL:-http://127.0.0.1:8090}
response=$(mktemp)
trap 'rm -f "$response"' EXIT

request() {
  local expected=$1 path=$2
  shift 2
  local actual
  actual=$(curl -sS --max-time 10 -o "$response" -w '%{http_code}' "$base_url$path" "$@")
  if [[ "$actual" != "$expected" ]]; then
    echo "Expected HTTP $expected from $path, got $actual" >&2
    exit 1
  fi
}

if ! curl -fs --retry 20 --retry-connrefused --retry-delay 1 --max-time 3 \
  "$base_url/actuator/health/readiness" | jq -e '.status == "UP"' >/dev/null; then
  echo "Gateway at $base_url did not become ready" >&2
  exit 1
fi

for scenario in '7 201 Authorized' '8 201 Declined' '0 503 BankUnavailable' 'X 400 Rejected'; do
  read -r digit code status <<< "$scenario"
  body=$(printf '{"cardNumber":"222240534324000%s","expiryMonth":4,"expiryYear":2099,
    "currency":"GBP","amount":1050,"cvv":"012"}' "$digit")
  request "$code" /payments -H 'Content-Type: application/json' -d "$body"
  jq -e --arg status "$status" '.status == $status and (has("cvv") or has("cardNumber") | not)' \
    "$response" >/dev/null
  if [[ "$code" == 201 ]]; then
    id=$(jq -er '.id' "$response")
    jq -e --arg last "000$digit" '.cardNumberLastFour == $last' "$response" >/dev/null
    created=$(jq -cS . "$response")
    request 200 "/payments/$id"
    [[ "$(jq -cS . "$response")" == "$created" ]]
  else
    jq -e 'has("id") | not' "$response" >/dev/null
  fi
  echo "PASS $status"
done

request 415 /payments -H 'Content-Type: text/plain' -d '{}'
jq -e '.status == "Rejected" and (has("id") | not)' "$response" >/dev/null
echo "PASS unsupported content type"

request 200 /actuator/prometheus
grep -q '^payments_decisions_total{' "$response"
grep -q '^http_client_requests_seconds_bucket{' "$response"
grep -q '^http_server_requests_seconds_bucket{' "$response"
echo "PASS decision and latency metrics"
