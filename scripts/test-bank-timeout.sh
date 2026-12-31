#!/usr/bin/env bash
# Use only with this local Compose stack. This temporarily pauses its bank.
set -euo pipefail

cd "$(dirname "$0")/.."
address=$(docker compose port gateway 8090)
[[ "$address" == 127.0.0.1:* ]] || { echo "Expected a local Compose gateway" >&2; exit 1; }
base="http://$address"
response=$(mktemp)
paused=false

cleanup() {
  if [[ "$paused" == true ]]; then
    docker compose unpause bank-simulator
  fi
  rm -f "$response"
}
trap cleanup EXIT
trap 'exit 1' INT TERM HUP

pay() {
  local amount=$1
  curl -sS --max-time 10 -o "$response" -w '%{http_code}' "$base/payments" \
    -H 'Content-Type: application/json' \
    -d '{"cardNumber":"2222405343240007","expiryMonth":4,"expiryYear":2099,
         "currency":"GBP","amount":'"$amount"',"cvv":"012"}'
}

[[ "$(pay 101)" == 201 ]]
id=$(jq -er '.id' "$response")
created=$(jq -cS . "$response")
bank=$(docker compose ps -q bank-simulator)
[[ "$(docker inspect -f '{{.State.Status}}' "$bank")" == running ]]
paused=true
docker compose pause bank-simulator

curl -fsS --max-time 5 "$base/actuator/health/readiness" | jq -e '.status == "UP"' >/dev/null
[[ "$(curl -fsS --max-time 5 "$base/payments/$id" | jq -cS .)" == "$created" ]]
echo "PASS existing payment and readiness during bank pause"

code=$(pay 102)
if [[ "$code" != 504 ]]; then
  echo "Expected bank read timeout (504), got $code" >&2
  exit 1
fi
jq -e '.status == "BankTimeout" and (has("id") | not)' "$response" >/dev/null
echo "PASS timeout without a recorded payment ID"

docker compose unpause bank-simulator
paused=false
# Docker may report the interrupted health probe until the next successful check.
deadline=$((SECONDS + 20))
until [[ "$(docker inspect -f '{{.State.Health.Status}}' "$bank")" == healthy ]]; do
  if (( SECONDS >= deadline )); then
    echo "Simulator did not become healthy after unpausing" >&2
    exit 1
  fi
  sleep 1
done
# The timed-out request might have reached the bank. Use a separate attempt after recovery.
[[ "$(pay 103)" == 201 ]]
jq -e '.status == "Authorized" and .amount == 103' "$response" >/dev/null
echo "PASS distinct payment after bank recovery"
