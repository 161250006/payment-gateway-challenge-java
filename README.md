# Payment Gateway

A Java 17 / Spring Boot solution to the [Checkout.com payment gateway challenge](https://github.com/cko-recruitment#requirements).
A merchant can submit a card payment and retrieve the bank's decision by payment ID.

**Use synthetic cards only.** This is a single-merchant exercise with an in-memory store and a
local bank simulator. Anyone who can reach the API and knows a payment ID can read that payment.

## Architecture

![Payment gateway on port 8090, its in-memory repository, and the bank simulator on port 8080](docs/architecture.svg)

| Compose service | Host address | Role |
| --- | --- | --- |
| `gateway` | `http://localhost:8090` | Java 17 / Spring Boot. Accepts merchant payments and lookups. Also serves Swagger UI and Actuator. |
| `bank-simulator` | `http://localhost:8080` | Mountebank running the supplied [bank configuration](imposters/bank_simulator.ejs). Accepts bank authorization requests. |

Send merchant requests to **8090**. Both services accept `POST /payments` but their payloads
differ. A valid POST goes through the gateway's `BankClient` to the bank. Inside Compose the
client uses `http://bank-simulator:8080`. A gateway started in the IDE uses
`http://localhost:8080`. Port 2525 is internal to the simulator for administration and health checks.

`GET /payments/{id}` reads only the gateway's in-memory store. A recorded decision remains
available during a bank outage and disappears on gateway restart.

## Run the demo

With Docker and the Compose plugin, run these commands from the repository root.

```sh
docker compose up -d --build --wait --wait-timeout 60
./scripts/smoke-test.sh
```

The multi-stage build runs the tests and copies the executable JAR into a Java 17 runtime image.
The gateway runs as a non-root user. Compose waits for the bank's imposter to load and publishes
the gateway and bank on the loopback interface. The simulator's admin port stays internal.
The gateway health check calls the readiness endpoint. During shutdown, Spring allows
8 seconds per phase to drain requests. Compose allows 15 seconds before forcing an exit.

- [Swagger UI](http://localhost:8090/swagger-ui/index.html) lets you send a test payment.
- [OpenAPI YAML](http://localhost:8090/v3/api-docs.yaml) and
  [JSON](http://localhost:8090/v3/api-docs) describe the merchant endpoints.
- `docker compose logs -f gateway` follows requests. `docker compose down` stops both services.

### Run from source

Use JDK 17 for both the project SDK and Gradle JVM in IntelliJ. The wrapper supplies Gradle.
The test suite runs without a live bank or Docker.

```sh
./gradlew clean build
docker compose up -d bank-simulator
java -jar build/libs/payment-gateway.jar
```

Alternatively, run `PaymentGatewayApplication` from the IDE or use `./gradlew bootRun`.
Choose one gateway process per port. If the host ports are busy, stop the previous stack first.

## Contract-first API

Edit [openapi.yaml](src/main/resources/openapi.yaml) to change the merchant API.
The [Gradle build](build.gradle) runs OpenAPI Generator before `compileJava`. It generates
`PaymentsApi` with the Spring MVC mappings, request binding and method signatures.
[PaymentGatewayController](src/main/java/com/checkout/payment/gateway/controller/PaymentGatewayController.java)
implements `createPayment` and `getPayment`. The starter's singular lookup path is a small
compatibility handler outside the published contract.

```sh
./gradlew openApiGenerate    # Inspect the interface without compiling
./gradlew test               # Regenerate as needed, compile and run both suites
```

The generated file is
`build/generated/openapi/src/main/java/com/checkout/payment/gateway/api/PaymentsApi.java`.
Gradle recreates it after a clean build. Keep changes in the YAML and the handwritten
implementation. In IntelliJ, reload the Gradle project after the first generation.

The request and response records stay handwritten to retain redacted request logging, UTC
expiry validation and an immutable masked response. A model test compares their fields with the
contract. Springdoc loads the packaged YAML for Swagger UI. Integration tests compare the
published JSON and YAML with the source contract.

## Create and retrieve a payment

Send the six required fields as JSON. The example uses GBP 10.50. The shell examples use
`curl` and `jq`.

```sh
base=http://localhost:8090
payment=$(curl -fsS "$base/payments" -H 'Content-Type: application/json' -d '{
  "cardNumber": "2222405343240007",
  "expiryMonth": 4,
  "expiryYear": 2099,
  "currency": "GBP",
  "amount": 1050,
  "cvv": "012"
}')
echo "$payment" | jq
id=$(echo "$payment" | jq -r .id)
curl -fsS "$base/payments/$id" | jq
```

`POST /payments` returns **201 Created** and a relative `Location` header for either bank
decision. A decline is a completed payment attempt that the merchant can reconcile.
`GET /payments/{id}` returns **200 OK** with the same representation.

```json
{
  "id": "769f5f24-a0e2-44a3-8137-f7718ccffd05",
  "status": "Authorized",
  "cardNumberLastFour": "0007",
  "expiryMonth": 4,
  "expiryYear": 2099,
  "currency": "GBP",
  "amount": 1050
}
```

The ID is generated per attempt. The starter's `GET /payment/{id}` remains a compatibility alias.

### Input rules and assumptions

| Field | Contract |
| --- | --- |
| `cardNumber` | String of 14–19 ASCII digits. No spaces, separators or Luhn check. |
| `expiryMonth`, `expiryYear` | Integers, month 1–12 and a four-digit year. The combined month must be strictly after the current UTC month. |
| `currency` | Exactly one of `GBP`, `USD`, `EUR`. Codes are case-sensitive. |
| `amount` | Positive 64-bit integer in minor units. Zero-value checks and refunds are outside scope. |
| `cvv` | String of 3 or 4 ASCII digits. Leading zeros are significant. |

JSON field names use camelCase. Unknown or duplicate properties, numeric card data, quoted
amounts and fractional amounts are rejected. This keeps a client mistake from changing a charge.

### Decisions and failures

| Scenario | HTTP | Body status | Stored |
| --- | --- | --- | --- |
| Simulator card ending in 1, 3, 5, 7 or 9 | 201 | `Authorized` | Yes |
| Simulator card ending in 2, 4, 6 or 8 | 201 | `Declined` | Yes |
| Invalid payment or malformed JSON | 400 | `Rejected` | No |
| Unsupported request media type | 415 | `Rejected` | No |
| Invalid UUID / unknown UUID | 400 / 404 | `InvalidId` / `NotFound` | Read only |
| Unexpected bank response, e.g. missing boolean or HTTP 400 | 502 | `BankError` | No |
| Simulator card ending in 0, bank 5xx or connection failure | 503 | `BankUnavailable` | No |
| Bank connection or read timeout | 504 | `BankTimeout` | No |

For example, changing the sample amount to zero returns the following **400** response.
No request reaches the bank and no payment ID is issued.

```json
{
  "status": "Rejected",
  "message": "Payment validation failed",
  "errors": { "amount": "must be greater than zero" }
}
```

**Do not blindly retry a POST.** Each submission is independent. After a timeout the bank may
have authorized a charge even though the gateway received no decision. The gateway makes no
application-level retries. Reconcile an uncertain outcome with the bank before resubmitting.

## Design and trade-offs

1. Spring MVC parses the JSON and applies Bean Validation before invoking the payment service.
   A UTC clock makes the month boundary independent of the host time zone.
2. `BankClient` owns the simulator contract. It sends `card_number`, `expiry_date` in
   `MM/YYYY`, `currency`, `amount` and `cvv` to the bank's `POST /payments`. Only an HTTP 200
   with a boolean `authorized` is a decision. Only the simulator interprets the last digit.
3. `PaymentGatewayService` assigns a UUID and stores an immutable `Payment` after a decision.
   The same record is returned on reads. Its shape excludes the full card number, CVV and bank
   authorization code. The last four digits stay a string. Reads never contact the bank.
4. `PaymentsRepository` uses a concurrent map. It is process-local, unbounded and cleared at
   restart. A crash between bank authorization and storage can lose an outcome.

For a real deployment, authenticate merchants and scope every lookup to the merchant. Use TLS,
tokenization, controlled access to operational endpoints and a retention policy. Persist a
merchant-scoped idempotency key and attempt before calling the bank, then reconcile uncertain
outcomes using a bank-supported reference. A local lock alone cannot close the crash window.

## Operations

| Environment variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8090` | Merchant API, Swagger and Actuator |
| `BANK_BASE_URL` | `http://localhost:8080` | Compose overrides this with `http://bank-simulator:8080` |
| `BANK_CONNECT_TIMEOUT` | `1s` | Time limit for connecting to the bank |
| `BANK_READ_TIMEOUT` | `3s` | Socket read timeout for the bank response |

Each payment response carries `X-Request-Id` and `Cache-Control: no-store`. The gateway creates
a fresh request ID, puts it in the logging context and passes it to the bank. A later GET has
its own request ID. Use the payment ID for retrieval and the request ID to investigate a
single HTTP exchange. Search the gateway
logs for the request ID to correlate the route, HTTP status and duration with the payment ID
or bank failure reason. The gateway logs route templates and excludes bodies and card data.
Keep wire-level logging disabled. The simulator can inspect requests, so use test data only.

```sh
curl -fsS http://localhost:8090/actuator/health/readiness
curl -fsS http://localhost:8090/actuator/prometheus | \
  grep -E '^(payments_decisions_total|http_(server|client)_requests_seconds_count)'
```

- `/actuator/health/liveness` and `/actuator/health/readiness` report application state.
  A bank outage still allows reads. Probe the payment flow separately.
- `payments_decisions_total` counts recorded decisions by status. Compare the decline ratio
  against the normal baseline. A higher decline ratio differs from a rise in HTTP 5xx responses.
- `http_server_requests_seconds` tracks inbound requests. Check POST 400s for integration
  mistakes. For POST 5xxs, compare `http_client_requests_seconds` with the bank failure logs.
  Payment IDs and request IDs stay out of metric labels.
- Both HTTP timers expose cumulative buckets at 100 ms, 500 ms, 1 s and 3 s. These are
  measurement boundaries. They do not impose a latency objective.

For example, with a Prometheus server scraping Actuator, the following query gives the fraction
of bank calls taking **over 500 ms** in the past five minutes. With no calls the ratio is
undefined. Check traffic volume alongside the ratio. The demo exposes the scrape endpoint only.

```promql
1 - sum(rate(http_client_requests_seconds_bucket{uri="/payments",le="0.5"}[5m]))
  / sum(rate(http_client_requests_seconds_count{uri="/payments"}[5m]))
```

## Verification

Use JDK 17. All JUnit tests live under [src/test/java/com/checkout/payment/gateway](src/test/java/com/checkout/payment/gateway/).
Run either suite or the complete build from the repository root.

```sh
./gradlew unitTest          # Unit tests only
./gradlew integrationTest   # Spring MVC integration tests only
./gradlew test              # Both suites, including parameterized cases
```

| Suite | Test class | What it verifies |
| --- | --- | --- |
| Unit | [PaymentRequestTest](src/test/java/com/checkout/payment/gateway/model/PaymentRequestTest.java) | Fixed-clock expiry boundaries, card data and amount validation. |
| Unit | [PaymentContractTest](src/test/java/com/checkout/payment/gateway/model/PaymentContractTest.java) | Record fields and required properties match the YAML schemas. |
| Unit | [PaymentGatewayServiceTest](src/test/java/com/checkout/payment/gateway/service/PaymentGatewayServiceTest.java) | 36 payments on six threads with a stub bank and real repository. Checks for lost writes, mixed-up results and extra bank calls. |
| Integration | [PaymentGatewayControllerTest](src/test/java/com/checkout/payment/gateway/controller/PaymentGatewayControllerTest.java) | Spring context, request binding, validation, responses, errors, saved data, observability and published API contract. |

The integration class has the JUnit tag `integration`. MockMvc exercises Spring MVC and
`MockRestServiceServer` intercepts the bank client's HTTP calls. Every unexpected bank call
fails the test. Neither suite requires Docker. Reports are in
`build/reports/tests/<task>/index.html`, where `<task>` is the Gradle task name.

### End-to-end checks with Docker

`./scripts/smoke-test.sh` needs Bash, curl, jq and the running stack. It checks both decisions,
reads each back and checks local rejection, bank unavailability, media type errors and metrics.
Set `BASE_URL` to target another local gateway.

For a local failure drill, run `./scripts/test-bank-timeout.sh` with the Compose stack running.
It pauses this project's simulator for about three seconds. Other payments can time out during
the pause. It verifies retrieval and readiness, checks for HTTP 504 without a payment ID, then
resumes the bank and submits a distinct payment. If interrupted before cleanup completes, run
`docker compose unpause bank-simulator`. The drill requires synthetic traffic only.

The GitHub Actions workflow builds the image, waits for both containers to become healthy
and runs both scripts on pushes and pull requests.

The simulator configuration in `imposters/` and the supplied `.editorconfig` are unchanged.
