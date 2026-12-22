# Chubb APAC Claims MVP repository audit

| Audit detail | Value |
| --- | --- |
| Repository | `D:\JOC PROJECT\chubb-apac-claims-mvp` |
| Branch | `claims-mvp` |
| Audited commit | `828bb3563340b3816e887bb0115a3ce779a12024` |
| Snapshot date | 22 December 2026 |
| Working tree at audit time | Clean |
| Evidence | Tracked source and configuration, Git history, local Maven Surefire reports, earlier build and browser results, read-only API requests, and Docker Compose status |

The audit covered the motor and property claims workflow from submission through decision. It used the existing deployment and test reports. The audit itself made no changes to the application or its data and did not rerun Maven, rebuild the stack, or reset the volumes. Runtime values below describe the snapshot. A fresh installation has eight claims.

## Current status (re-checked at `33160b0`)

The sections below record the original audit of `828bb35` and are kept unchanged as evidence. This table shows where each finding stands now.

| Priority | Original finding | Status | Resolution |
| --- | --- | --- | --- |
| P1 | No concurrent decision test | **Fixed** | `concurrentSettlementAndRejectionEmitOneDecision` races settle and reject over HTTP: one 200, one 409, one decision event. `8425bcb` |
| P1 if required | No separate settlement and payment totals | **Out of scope by decision** | The brief asks for open liability exposure. Settled and paid totals and a payment ledger are documented as cut in [README.md](README.md) and [ADR.md](ADR.md). `8425bcb` |
| P2 | No forced outbox rollback test | **Fixed** | `outboxInsertFailureRollsBackDecision` forces a real H2 insert failure and checks the claim is unchanged. `8425bcb` |
| P2 | No committed browser walkthrough | **Partly fixed** | Playwright snapshots, screenshots, and console logs from the pick-up verification are committed in [.playwright-mcp/](.playwright-mcp). There is no replayable browser script. [smoke-check.ps1](scripts/smoke-check.ps1) covers API, timeline, and exposure. `33160b0`, `9509e95` |
| P2 | Limited journal detail on challenged AI suggestions | **Fixed** | [AI_JOURNAL.md](AI_JOURNAL.md) is now a session log with prompts, accepted, challenged, and overridden items. |
| P3 | Branch name absent from setup docs | **Fixed** | [README.md](README.md) names `claims-mvp` and `compose.yaml`. `8425bcb` |
| P3 | Nine claims in the existing deployment | **Fixed** | `scripts/reset-demo.ps1 -Apply` restores the eight seeded claims. `9509e95` |

**Added since the audit:**
- `Idempotency-Key` on claim creation, with a database unique index.
- Checks on attachment bytes and size.
- Correlation IDs on responses and logs.
- Staff pick-up with an assignee guard.
- A team workload endpoint.
- Commits: `9509e95`, `f91118f`.

**Tests now:** 11 pass, 0 fail. That is 8 integration tests and 3 unit tests, run with Maven on Java 21.

**Still open:** the projection assumes a single consumer worker. There is no OpenAPI contract. One Angular component serves both roles.

## Executive summary

| Area | Verdict | Finding |
| --- | --- | --- |
| [1. Backend tests](#1-backend-tests) | Partial | Five tests passed. The conflict assertions run sequentially. Concurrent decisions and outbox rollback lack tests. |
| [2. Queue and Kafka](#2-queue-and-kafka) | Pass | The queue reads the transactional `claims` table. The README and ADR agree. |
| [3. Exposure math](#3-exposure-math) | Partial | Settlement and rejection release the open estimate. The app has no separate settled or paid totals. |
| [4. Outbox and Kafka guards](#4-outbox-and-kafka-guards) | Pass for one instance | Claim writes and outbox inserts share a transaction. The consumer deduplicates event IDs and checks claim versions. |
| [5. Configuration and documentation](#5-configuration-and-documentation) | Partial | Ports, routing, topic and event names align. Setup documentation omits the branch name. |
| [6. Git history and AI journal](#6-git-history-and-ai-journal) | Partial | The code supports the main design claims. Some execution evidence resides outside Git. |
| [7. Cold start and reset](#7-cold-start-and-reset) | Pass for documented procedure | Compose validation succeeded. All three services were running. One additional settled claim persisted from the browser walkthrough. |

**Verdict criteria.** Pass means evidence supports the requested behavior within the stated scope. Partial means a requested capability or verification step is missing. Fail marks an individual criterion with no implementation or test. Separate payment accounting was outside the original MVP scope and is assessed here because the audit explicitly asks about it.

## 1. Backend tests

**Verdict — Partial.** The five test methods passed in the recorded run. They cover workflow validation, sequential conflicts, duplicate delivery, stale snapshots and decimal exposure calculations.

### Five test methods

| Method | Evidence | Assertions |
| --- | --- | --- |
| `claimantCanRespondAndStaffCanSettleAfterReview()` | [ClaimStatusTest.java, lines 12–17](backend/src/test/java/demo/chubb/claims/workflow/ClaimStatusTest.java#L12-L17) | Submission can move through an information request and response to settlement. A submitted claim can also be rejected directly. |
| `finalStatesRejectEveryAction()` | [ClaimStatusTest.java, lines 20–26](backend/src/test/java/demo/chubb/claims/workflow/ClaimStatusTest.java#L20-L26) | Every action on `SETTLED` or `REJECTED` throws `ResponseStatusException`. This test checks the exception type. |
| `staffMustWaitForRequestedInformation()` | [ClaimStatusTest.java, lines 29–32](backend/src/test/java/demo/chubb/claims/workflow/ClaimStatusTest.java#L29-L32) | Settlement while waiting for information and an unsolicited response to a submitted claim both throw exceptions. |
| `runsHttpWorkflowThroughKafkaAndKeepsExposureIdempotent()` | [ClaimsIntegrationTest.java, lines 42–96](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L42-L96) | Uses MockMvc, H2 and embedded Kafka. Checks creation, 401/404/403 access responses, correlation ID propagation, information exchange, attachment bytes, two 409 conflicts, rejection, settlement, audit order, duplicate replay and exposure by currency. |
| `olderSnapshotCannotReopenDecidedClaim()` | [ClaimsIntegrationTest.java, lines 99–105](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L99-L105) | Calls `messaging.project` directly with a settled v2 followed by a submitted v1. Audit versions read back as 1 then 2, and no THB exposure reappears. This exercises the projection directly. |

### Recorded execution

| Suite | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| `ClaimStatusTest` | 3 | 0 | 0 | 0 |
| `ClaimsIntegrationTest` | 2 | 0 | 0 | 0 |
| **Total** | **5** | **0** | **0** | **0** |

The following local reports were present during the audit. [`.gitignore`](.gitignore#L1) excludes `target/`, so a fresh checkout needs a test run to generate them.

- `backend/target/surefire-reports/demo.chubb.claims.workflow.ClaimStatusTest.txt`
- `backend/target/surefire-reports/demo.chubb.claims.ClaimsIntegrationTest.txt`

To reproduce the backend suite with Java 21 and Maven, run from the repository root.

```sh
cd backend
mvn test
```

The integration configuration uses in-memory H2, disables the seed runner and starts one embedded Kafka partition. [ClaimsIntegrationTest.java, lines 28–34](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L28-L34)

### Locking and conflicts

**Pass for implementation and sequential 409 responses. Fail for concurrent test coverage.** The service requests a locked read before validating the next state. The repository conditionally adds `FOR UPDATE` to the SQL query. [ClaimService.java, lines 34–38](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java#L34-L38) · [ClaimRepository.java, lines 50–54](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L50-L54)

```java
ClaimStatus next = claims.get(id, actor, true).status().transition(action);
```

The HTTP test checks settlement while information is pending, then attempts settlement after a completed rejection. [ClaimsIntegrationTest.java, lines 62–76](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L62-L76)

```java
decision(path, "REJECTED", 200);
decision(path, "SETTLED", 409);
```

Both calls execute in sequence. A simultaneous settle/reject test would need to demonstrate one successful decision, one conflict, a single final state and one decision event. No test forces an outbox insert failure to prove that the claim update rolls back.

## 2. Queue and Kafka

**Verdict — Pass.** `GET /api/claims` reads the transactional `claims` table directly. Staff receive all rows sorted by update time and ID. Claimants receive rows filtered by their own `claimant_ref`. [ClaimsController.java, lines 49–52](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java#L49-L52) · [ClaimRepository.java, lines 18–22](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L18-L22) · [ClaimRepository.java, lines 42–48](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L42-L48)

```java
String order = " ORDER BY updated_at DESC, id";
if (identity.role() == DemoIdentity.Role.STAFF) {
    return db.query(SELECT + order, CLAIM);
}
return db.query(SELECT + " WHERE claimant_ref = ?" + order, CLAIM, identity.ref());
```

The shared `SELECT` ends in `FROM claims`. The detail endpoint combines the current claim with audit entries through its current version. [ClaimsController.java, lines 54–58](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java#L54-L58)

```mermaid
flowchart TD
    UI[Angular application] -->|Commands| API[Spring REST API]
    API --> Service[ClaimService]
    subgraph TX[Single database transaction]
        Claims[(claims)]
        Outbox[(claim_outbox)]
    end
    Service --> Claims
    Service --> Outbox
    Claims --> Queue[Current claim and queue reads]
    Queue --> UI
    Outbox --> Publisher[Scheduled publisher]
    Publisher --> Topic[Kafka claims.events.v1]
    Topic --> Consumer[Projection consumer]
    Consumer --> Audit[(claim_events)]
    Consumer --> Exposure[(claim_exposure)]
    Audit --> Timeline[Status timeline]
    Exposure --> Summary[Open liability summary]
    Timeline --> UI
    Summary --> UI
```

| Feature | Source | When it reflects changes |
| --- | --- | --- |
| Queue, current status and claim fields | `claims` | After the command commits and the client refreshes |
| Workload counters | Angular calculations over the fetched queue | With the current queue snapshot |
| Timeline | `claim_events` | After Kafka consumption |
| Open liability | `claim_exposure` | After Kafka consumption |

Angular fetches queue and exposure separately and polls every three seconds when idle. [app.ts, lines 39–46](frontend/src/app.ts#L39-L46) · [app.ts, lines 62–65](frontend/src/app.ts#L62-L65) · [app.ts, lines 97–103](frontend/src/app.ts#L97-L103) · [claims-api.ts, lines 54–56](frontend/src/claims-api.ts#L54-L56)

**Documentation parity — Pass.** The README describes the queue becoming current before the projections catch up. The ADR identifies REST as the authoritative read path and Kafka as the source of audit and exposure updates. [README.md, lines 44–55](README.md#L44-L55) · [ADR.md, line 16](ADR.md#L16) · [ADR.md, line 70](ADR.md#L70)

## 3. Exposure math

**Verdict — Partial.** The MVP treats the estimate as the open liability. Closing a claim removes that estimate from the open sum. It does not establish an independently measured reserve, settlement amount or payment.

| Criterion | Verdict | Evidence |
| --- | --- | --- |
| Sum open estimates and separate currencies | Pass | Decimal sums grouped by market and currency |
| Release on settlement | Pass | `SETTLED` maps to `is_open = false` |
| Release on rejection | Pass | `REJECTED` maps to `is_open = false` |
| Prevent stale events from reopening exposure | Pass | Version check and direct projection test |
| Track settlement totals separately | Fail | No separate settlement amount or aggregate |
| Track actual payments | Fail | No paid amount, payment status or payment ledger |

[ClaimStatus.java, lines 27–29](backend/src/main/java/demo/chubb/claims/workflow/ClaimStatus.java#L27-L29) defines the open states.

```java
public boolean isOpen() {
    return this != SETTLED && this != REJECTED;
}
```

The projection stores a single snapshot per claim and calculates totals using the following query. [ExposureProjection.java, lines 25–37](backend/src/main/java/demo/chubb/claims/exposure/ExposureProjection.java#L25-L37)

```sql
SELECT market, currency, COUNT(*) AS open_count, SUM(estimated_amount) AS total
FROM claim_exposure WHERE is_open = TRUE GROUP BY market, currency ORDER BY market, currency
```

The decision request accepts `outcome` and `reason`. The exposure table retains `estimated_amount` and `is_open`. There is no independent `settled_amount` or `paid_amount` field. A closed currency bucket disappears when its last open claim closes. [ClaimsController.java, lines 134–136](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java#L134-L136) · [schema.sql, lines 38–45](backend/src/main/resources/schema.sql#L38-L45) · [README.md, line 55](README.md#L55)

### Arithmetic verified by the integration test

| Step | SGD open | MYR open |
| --- | ---: | ---: |
| Submit SGD 100.10, SGD 0.20 and MYR 205.50 | 100.30 | 205.50 |
| Reject the SGD 100.10 claim | 0.20 | 205.50 |
| Replay its submission and settle the remaining SGD claim | No open row | 205.50 |

The test also verifies counts and audit history after replay. [ClaimsIntegrationTest.java, lines 53–60](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L53-L60) · [Lines 75–95](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L75-L95)

### Live exposure snapshot

| Market | Currency | Open claims | Open estimate |
| --- | --- | ---: | ---: |
| Australia | AUD | 1 | 8,350.00 |
| Hong Kong | HKD | 1 | 18,200.00 |
| Malaysia | MYR | 1 | 7,200.00 |
| Philippines | PHP | 1 | 94,500.00 |
| Singapore | SGD | 1 | 12,450.00 |
| Thailand | THB | 1 | 58,700.00 |

The Philippine motor claim with a PHP 121.25 estimate was settled. Only the PHP 94,500.00 property claim contributed to the Philippine open total. The API returned six currency groups and performed no FX conversion.

## 4. Outbox and Kafka guards

**Verdict — Pass for the documented single-instance design.** The following checks are executable code and database constraints.

### Transaction boundary

Both `ClaimService.submit` and `ClaimService.act` carry `@Transactional`. Each writes the claim and calls `messaging.enqueue` synchronously before returning. [ClaimService.java, lines 23–31](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java#L23-L31) · [Lines 34–56](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java#L34-L56)

```java
claims.insert(claim);
messaging.enqueue(ClaimEvent.from(claim, ClaimEvent.SUBMITTED, actor.ref(), correlationId));
```

```java
claims.updateStatus(id, next, Instant.now());
Claim updated = claims.get(id, actor, false);
messaging.enqueue(ClaimEvent.from(updated, eventType, actor.ref(), correlationId));
```

The repository and messaging component use Spring-managed `JdbcTemplate` against the configured datasource. The outbox insert joins the caller's transaction. A serialization failure raises `IllegalStateException`, allowing rollback. [ClaimMessaging.java, lines 39–52](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L39-L52) · [application.yml, lines 1–6](backend/src/main/resources/application.yml#L1-L6)

```sql
INSERT INTO claim_outbox (claim_id, payload) VALUES (?, ?)
```

### Publish, acknowledge and retry

The publisher runs on a 750 ms fixed delay, reads up to 50 rows in `sequence_id` order, and sends each JSON payload using the claim UUID as key. It waits for acknowledgement before deleting that row. An error stops the current batch and leaves the pending record available for retry. A crash after acknowledgement and before deletion can resend an event. [ClaimMessaging.java, lines 100–122](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L100-L122)

```java
kafka.send(ClaimMessaging.TOPIC, event.claimId().toString(), event.payload()).get(8, TimeUnit.SECONDS);
db.update("DELETE FROM claim_outbox WHERE sequence_id = ?", event.sequence());
```

Kafka uses one partition, one replica, producer `acks: all`, disabled consumer auto-commit and record-level acknowledgement. [application.yml, lines 11–24](backend/src/main/resources/application.yml#L11-L24)

### Deduplication and correlation

The listener deserializes JSON and calls the transactional `project` method. A matching event UUID returns early. For a new event, the audit insert and exposure change share one transaction. The audit record retains the correlation UUID. [ClaimMessaging.java, lines 54–67](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L54-L67) · [Lines 124–128](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L124-L128)

```java
boolean seen = Boolean.TRUE.equals(db.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM claim_events WHERE event_id = ?)", Boolean.class, event.eventId()));
if (seen) {
    return;
}
```

The database enforces `event_id UUID PRIMARY KEY` and `UNIQUE (claim_id, claim_version)`. The Kafka replay test sends the original event UUID again and checks the audit size and exposure after a later event has been processed. [schema.sql, lines 26–36](backend/src/main/resources/schema.sql#L26-L36) · [ClaimsIntegrationTest.java, lines 86–95](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java#L86-L95)

### Version protection and ordering

The projection skips an incoming version at or below the stored version. A previously unseen older event can fill an audit gap while the exposure remains closed. The timeline query orders by claim version. [ExposureProjection.java, lines 18–29](backend/src/main/java/demo/chubb/claims/exposure/ExposureProjection.java#L18-L29) · [ClaimMessaging.java, lines 69–76](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L69-L76)

```java
if (!current.isEmpty() && current.getFirst() >= event.claimVersion()) {
    return;
}
```

| Incoming event | Current version | Exposure result |
| --- | --- | --- |
| Submitted v1 | None | Create open snapshot |
| Information requested v2 | 1 | Update open snapshot |
| Settled v3 | 2 | Close snapshot |
| Delayed submitted v1 | 3 | Keep snapshot closed |
| Replay of original settled v3 UUID | 3 | Skip at event deduplication |

### Remaining limitations

- Multiple publishers and concurrent projection workers require coordination. The current read-before-write checks assume a single worker.
- A different event UUID for an already recorded claim version can hit the unique constraint during the audit insert, before the exposure guard runs.
- HTTP create requests use correlation IDs for tracing. Retrying a create can produce another claim.
- There is no dedicated dead-letter topic or operator replay workflow.
- The test suite does not inject an outbox failure or race conflicting decisions.

The ADR documents the single-broker and single-publisher assumptions. [ADR.md, lines 65–71](ADR.md#L65-L71)

## 5. Configuration and documentation

**Verdict — Partial.** Port and Kafka settings agree across the application and documentation. The audited branch name is absent from the setup instructions.

The tracked Compose file is `compose.yaml`. The repository has no `docker-compose.yml` or Angular `src/environments` files. Angular uses relative `/api` requests with a development proxy and a containerized Nginx proxy.

| Item searched | Result and evidence | Verdict |
| --- | --- | --- |
| `18080` | Host API port maps to 8080 in the backend container. The source backend and Angular dev proxy use 18080. [compose.yaml](compose.yaml#L35-L40) · [application.yml](backend/src/main/resources/application.yml#L25-L27) · [proxy.conf.json](frontend/proxy.conf.json#L2) · [README](README.md#L14) | Pass |
| `4200` | Host web port maps to 80 in Nginx. [compose.yaml](compose.yaml#L44-L49) · [README](README.md#L14) | Pass |
| `8080` | Nginx proxies to `http://backend:8080` on the Compose network. [nginx.conf](frontend/nginx.conf#L7) · [backend Dockerfile](backend/Dockerfile#L10) | Pass |
| `9092` and `29092` | Host Kafka clients use `localhost:9092`. The backend container uses `kafka:29092`. [compose.yaml](compose.yaml#L5-L15) · [Backend environment](compose.yaml#L35) · [application.yml](backend/src/main/resources/application.yml#L12) | Pass |
| `claims-mvp` | Git reported the branch. The literal was absent from the audited README, ADR, Compose and Angular files. | Documentation gap |
| `claims.events.v1` | One topic declared by the Spring application. [ClaimMessaging.java](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L33) · [Topic declaration](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L100-L103) · [README](README.md#L53) · [ADR](ADR.md#L38) | Pass |

The app uses `fetch` with a relative API path. The development command loads `proxy.conf.json`. The Compose host ports can be overridden with `CLAIMS_API_PORT` and `CLAIMS_WEB_PORT`. [claims-api.ts, line 88](frontend/src/claims-api.ts#L88) · [package.json, line 6](frontend/package.json#L6) · [compose.yaml, lines 39–49](compose.yaml#L39-L49)

### Event contract

The one Kafka topic carries four event types. The constants match the ADR. [ClaimEvent.java, lines 15–18](backend/src/main/java/demo/chubb/claims/messaging/ClaimEvent.java#L15-L18) · [ADR.md, lines 38–45](ADR.md#L38-L45)

| Event type | Meaning | Verdict |
| --- | --- | --- |
| `claim.submitted` | Claim created | Pass |
| `claim.info_requested` | Staff requests information | Pass |
| `claim.info_provided` | Claimant responds | Pass |
| `claim.decided` | Staff settles or rejects the claim | Pass |

## 6. Git history and AI journal

**Verdict — Partial.** The implementation is traceable. A fresh clone cannot reproduce every recorded verification result from tracked files alone.

The audit used the following Git commands.

```sh
git log --stat -n 5
git log -p -- AI_JOURNAL.md
```

Only three commits existed at the audited revision.

| Commit | Subject | Files | Insertions |
| --- | --- | ---: | ---: |
| `828bb35` | docs: record local walkthrough, architecture, and AI decisions | 3 | 162 |
| `c2af1de` | feat: add role-based Angular views and local Compose stack | 15 | 8,670 |
| `06dece8` | feat: implement transactional claims workflow and projections | 20 | 982 |

The frontend lockfile accounts for 7,865 insertions. The backend commit combines schema, workflow, REST, Kafka, demo data and tests. The first commit introduced 14 lines in the journal. The frontend commit left the journal untouched. The documentation commit added its final two entries.

### Evidence for individual journal entries

| Journal entry | Repository or runtime evidence | Verdict |
| --- | --- | --- |
| [Lines 5–6](AI_JOURNAL.md#L5-L6) · Java, Angular, Kafka and modular monolith | [Maven dependencies](backend/pom.xml), [Angular dependencies](frontend/package.json), [Compose services](compose.yaml) and the four Java packages | Supported |
| [Line 7](AI_JOURNAL.md#L7) · Demo identity and ownership | [DemoIdentity.java](backend/src/main/java/demo/chubb/claims/claims/DemoIdentity.java) and [repository filtering](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L42-L54) | Supported |
| [Line 8](AI_JOURNAL.md#L8) · Currency-separated exposure | [Summary query](backend/src/main/java/demo/chubb/claims/exposure/ExposureProjection.java#L32-L38) and integration assertions | Supported |
| [Line 9](AI_JOURNAL.md#L9) · Single topic and outbox | [Publisher](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java#L100-L122) and [outbox schema](backend/src/main/resources/schema.sql#L20-L24) | Supported |
| [Line 10](AI_JOURNAL.md#L10) · Text and attachment submission | [Controller](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java#L77-L105), [Angular form](frontend/src/app.html) and attachment test | Supported |
| [Line 11](AI_JOURNAL.md#L11) · Workflow explanation | [README walkthrough](README.md#L42-L47) and [ADR state diagram](ADR.md#L18-L34) exist. Git alone cannot establish when the explanation was given relative to verification. | Content supported |
| [Line 12](AI_JOURNAL.md#L12) · Locking and deduplication | `FOR UPDATE` and event-ID guards exist. Concurrent decisions remain untested. | Implementation supported |
| [Line 13](AI_JOURNAL.md#L13) · Latest attachment only | A new request clears the preceding response and attachment. [ClaimRepository.java](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L66-L75) | Supported |
| [Line 14](AI_JOURNAL.md#L14) · Separate development broker | Source startup uses `docker compose -p chubb-claims-dev up -d kafka`. [README.md](README.md#L26-L40) | Supported by instructions |
| [Line 15](AI_JOURNAL.md#L15) · Occupied 8080 and slow Kafka readiness probe | [Final port mapping and probe](compose.yaml#L23-L40) exist. The original bind error and timeout logs were visible during development and have no committed record. | Partial Git evidence |
| [Line 16](AI_JOURNAL.md#L16) · Five passing backend tests | Five methods are tracked. Local Surefire reports confirm the run. [Build image](backend/Dockerfile#L4-L5) skips tests. | Local execution evidence |
| [Line 16](AI_JOURNAL.md#L16) · Angular production build | [Dockerfile](frontend/Dockerfile#L1-L11) runs `npm run build`. [angular.json](frontend/angular.json#L20-L28) defaults to production. The earlier build succeeded. No build report was committed. | Local execution evidence |
| [Line 16](AI_JOURNAL.md#L16) · Playwright walkthrough, visibility and download | The earlier browser run completed. A local `.playwright-mcp/repair-quote.txt` and the four-event synthetic claim corroborate parts of it. There is no tracked Playwright script or report. | Partial Git evidence |
| [Line 16](AI_JOURNAL.md#L16) · PHP exposure fell from 94,621.25 to 94,500.00 | The earlier browser run checked both values. The live API confirmed the final value and the settled PHP 121.25 claim. Git contains no historical API snapshot. | Partial Git evidence |

The journal captures design choices, reasons and shortcuts. It gives limited detail about AI proposals that were challenged or overridden. The missing execution artifacts limit independent reproduction from a checkout. No contradictory implementation claim was identified.

## 7. Cold start and reset

**Verdict — Pass for the documented procedure.** The existing stack was serving the API. `docker compose config --quiet` exited with code 0, and `docker compose config --services` listed `kafka`, `backend` and `frontend`. The audit did not perform a new cold start or delete any persistent data.

### Start from the repository root

```sh
docker compose up --build -d
docker compose ps
```

The previous build and startup succeeded. The backend waits for the Kafka TCP listener check. The frontend depends on backend container startup, so the API can take longer to become ready. For startup diagnostics, use `docker compose logs backend kafka`. [README.md, lines 5–20](README.md#L5-L20) · [compose.yaml, lines 23–49](compose.yaml#L23-L49)

| Service | Snapshot status | Published address |
| --- | --- | --- |
| Angular and Nginx | Running | [http://localhost:4200](http://localhost:4200) |
| Spring Boot | Running | `127.0.0.1:18080` |
| Kafka | Healthy | `127.0.0.1:9092` |

### Seed behavior and observed data

The transactional startup runner returns immediately when `claims` already contains rows. The eight seed claims include one settled Australian motor claim and one rejected Singapore property claim. [DemoSeed.java, lines 27–50](backend/src/main/java/demo/chubb/claims/claims/DemoSeed.java#L27-L50) · [ClaimRepository.java, lines 38–40](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java#L38-L40)

| Status | Fresh seed | Live snapshot |
| --- | ---: | ---: |
| Submitted | 5 | 5 |
| Information requested | 1 | 1 |
| Information provided | 0 | 0 |
| Settled | 1 | 2 |
| Rejected | 1 | 1 |
| **All claims** | **8** | **9** |
| **Open claims** | **6** | **6** |

The extra claim was `CLM-2DDF0AB4`, UUID `2ddf0ab4-3bdc-4103-8d6b-9c39ca3daad1`. It was a Philippine motor claim with a PHP 121.25 estimate and final version 4. Read-only requests through the Angular proxy confirmed the claim, current exposure and the following timeline.

| Version | Event | Status |
| --- | --- | --- |
| 1 | `claim.submitted` | `SUBMITTED` |
| 2 | `claim.info_requested` | `INFO_REQUESTED` |
| 3 | `claim.info_provided` | `INFO_PROVIDED` |
| 4 | `claim.decided` | `SETTLED` |

### Reset to the eight seed claims

**Destructive reset.** The commands below delete both Compose volumes for this project, including all additional claims, attachments, Kafka history and offsets. The next startup recreates the eight seed claims. This removes the extra synthetic settlement while retaining a newly seeded Australian settlement. These commands are documented for reference and were not run during the audit.

```sh
docker compose down -v
docker compose up --build -d
```

Use `docker compose down` to stop the stack while preserving data. The source-run backend uses a separate `backend/data/` directory and the documented development broker uses a different Compose project. [README.md, lines 16–40](README.md#L16-L40) · [compose.yaml, lines 41–53](compose.yaml#L41-L53)

## Prioritized findings

| Priority | Finding | Effect on the walkthrough or assessment |
| --- | --- | --- |
| P1 | No concurrent decision test | Simultaneous settlement and rejection have no test demonstrating exactly one successful decision. |
| P1 if required by the assessment | No separate settlement and payment totals | The dashboard can explain open estimates. It cannot report agreed settlement amounts or cash paid. |
| P2 | No forced outbox rollback test | The transactional design lacks an assertion covering a failed event insert. |
| P2 | No committed browser walkthrough | Reviewers cannot replay the exact Playwright verification from a fresh clone. |
| P2 | Limited journal detail on challenged AI suggestions | The reasons for accepted choices are clearer than the alternatives considered and overridden. |
| P3 | Branch name absent from setup documentation | A reviewer needs separate checkout guidance for `claims-mvp`. |
| P3 | Nine claims in the existing deployment | The initial queue differs from a fresh installation by one settled claim. |

The application demonstrates the original thin slice with authoritative REST reads, asynchronous Kafka updates, workflow validation and per-currency open exposure. The two main limits for a walkthrough are the lack of a concurrent locking test and the absence of separate settlement and payment accounting.
