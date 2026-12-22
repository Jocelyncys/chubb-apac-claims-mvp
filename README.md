# Chubb APAC Claims MVP

A local walkthrough for motor and property claims. The Angular app serves claimants and claims staff. Spring Boot owns claim state, H2 stores it, and Kafka carries events that update the claim timeline and exposure summary.

## Run locally

Use branch `claims-mvp` and Docker with Compose v2. The Compose file is [compose.yaml](compose.yaml). From the repository root, run:

```sh
docker compose up --build -d
docker compose ps
```

Open [http://localhost:4200](http://localhost:4200). If the app is still starting, check `docker compose logs backend kafka`. The API is at `http://localhost:18080/api`, and Kafka listens on `localhost:9092`. All three published ports are loopback-only. Set `CLAIMS_WEB_PORT`, `CLAIMS_API_PORT`, or `CLAIMS_KAFKA_PORT` to change a published port.

```sh
docker compose down
```

### Reset and smoke check

Compose keeps the database and Kafka volumes across restarts. Preview the reset in PowerShell from the repository root, then pass `-Apply` to clear walkthrough data and restart with eight fresh seed claims. The reset targets the named Compose project and deletes its two volumes, including all locally created claims, attachments, and Kafka history.

```powershell
.\scripts\reset-demo.ps1
.\scripts\reset-demo.ps1 -Apply
.\scripts\smoke-check.ps1
```

The reset defaults to `chubb-apac-claims-mvp`. For a separate demo stack, pass its explicit project name with `-ProjectName`. Additional names must start with `chubb-apac-claims-mvp-`. The smoke check is read-only. It waits for the API, verifies correlation ID echo and a Kafka decision timeline, and compares open counts and amounts by market and currency with the staff queue. Run it when the queue is idle and pass `-BaseUrl` for a different web port.

The equivalent destructive reset for the current Compose project is:

```sh
docker compose down -v
docker compose up --build -d
```

### Run from source

Use Java 21, Maven 3.9+, and Node 22.12+ on the Node 22 line. On PowerShell use `npm.cmd` if script execution blocks `npm`. [Spring Boot requirements](https://docs.spring.io/spring-boot/3.5/system-requirements.html) · [Angular version compatibility](https://angular.dev/reference/versions)

```sh
# Terminal 1, repository root
docker compose -p chubb-claims-dev up -d kafka

# Terminal 2, repository root
cd backend
mvn spring-boot:run

# Terminal 3, repository root
cd frontend
npm ci
npm start
```

Run `docker compose down` before switching from the full stack to free the ports. The dev Compose project keeps its Kafka data separate from the full stack. The source-run backend writes to `backend/data/` and connects to `localhost:9092`. Stop the dev broker with `docker compose -p chubb-claims-dev down`.

## Walkthrough

1. Start as **APAC officer · Claims staff**. The eight seed claims cover motor and property across Singapore, Malaysia, Australia, Hong Kong, Thailand, and the Philippines. The team table shows open work, claims waiting on the claimant, the oldest open claim, and decisions with average time to decision for both officers. Open liability totals arrive through Kafka and remain in local currency.
2. Filter the queue to **Unassigned** and pick up a claim. The timeline records who picked it up. Switch to **Singapore officer**: the same claim is read-only for them, and the API returns 409 if they try to act on it.
3. Switch to **Maya Tan · Claimant** and submit a new claim, or open the seeded Singapore property claim that asks for a plumber's report. The claimant sees only their own claims. Until an officer picks a claim up, Maya can **edit** its line, estimate, and description, or **withdraw** it. The exposure total follows the new estimate, and a withdrawn claim leaves it.
4. As **Claims staff**, open the newly submitted claim and request information. Switch to Maya and send a response, optionally with a PDF or UTF-8 TXT attachment up to 2 MiB.
5. As staff, settle or reject the claim and record a reason. Switch to Maya to see the decision and status timeline. The exposure projection removes the closed claim from its currency bucket. Alex Lim's seeded claims include both a settlement and a rejection.

## Architecture

A **modular monolith** keeps one application, one transactional store and one release for the sprint. The four Java packages separate claim ownership and REST commands, workflow rules, exposure math, and Kafka transport. This keeps the eventual-consistency boundary visible without introducing service discovery, remote workflow calls, or multiple databases.

REST owns command validation and current claim reads. The claim update and outbox event commit together. The publisher sends JSON to `claims.events.v1`, keyed by claim UUID. The consumer writes a timeline entry and updates exposure in one transaction. The queue can show a change before the timeline and exposure catch up. See [ADR.md](ADR.md) for event fields and operational trade-offs.

A claim is open while submitted, awaiting information, or awaiting review of a response. Its estimate contributes to open reserve by market and currency. Settlement or rejection releases that estimate from the open reserve when Kafka updates the projection. Separate settled and paid totals, a payment ledger, and FX conversion are intentionally outside the MVP.

### REST endpoints

Include `X-Demo-Actor: staff-apac`, `staff-sg`, `maya-tan`, or `alex-lim`. Spring echoes a supplied UUID in `X-Correlation-Id` or generates one, including on errors handled by the API. A malformed ID returns 400 with a generated correlation ID. The backend logs the ID and carries it through Kafka for successful mutations. The proxy can reject oversized requests before they reach Spring.

| Method and route | Who can use it | Body |
| --- | --- | --- |
| `GET /api/session` | Any demo actor | — |
| `GET /api/claims` | Staff or claimant, scoped by owner | — |
| `GET /api/claims/{id}` | Staff or owner | — |
| `POST /api/claims` | Claimant | JSON `market`, `line` (`MOTOR` or `PROPERTY`), `estimatedAmount`, `description` |
| `PUT /api/claims/{id}` | Owner, while submitted and unassigned | JSON `line`, `estimatedAmount`, `description` |
| `POST /api/claims/{id}/withdraw` | Owner, while submitted and unassigned | — |
| `POST /api/claims/{id}/assign` | Staff | — |
| `POST /api/claims/{id}/info-request` | Staff | JSON `note` |
| `POST /api/claims/{id}/info-response` | Owner | Multipart `note` and/or `file` |
| `GET /api/claims/{id}/attachment` | Staff or owner | — |
| `POST /api/claims/{id}/decision` | Staff | JSON `outcome` (`SETTLED` or `REJECTED`) and `reason` |
| `GET /api/exposure` | Staff | — |
| `GET /api/workload` | Staff | — |

Invalid transitions return HTTP 409. Staff pick up an open, unassigned claim with `assign`; repeating it as the same officer is a no-op, and a claim held by another officer returns 409. Requesting information or deciding on an unassigned claim picks it up implicitly. Only the assignee can act on an assigned claim. Reassignment and release are out of scope.

A claimant can amend or withdraw a claim only while it is `SUBMITTED` and nobody has picked it up; afterwards both return 409. Withdrawal is a closed status, not a delete: insurers keep claim records for audit, regulators, and fraud checks, and the event history stays consistent. The market cannot be amended because it fixes the currency and jurisdiction, so a wrong market means withdraw and re-submit. A retry of the original create after an amendment returns 409.

Input validation: the actor header must name a demo identity (401), the role must match (403), and another claimant's claim returns 404 so its existence is not revealed. Path IDs must be UUIDs (400). JSON bodies bind only their declared fields, so extra fields such as `status` or `assigneeRef` are ignored. Amounts must be at least 0.01 with two decimals, text is required and at most 1,000 characters, and every free-text field rejects control characters other than line breaks and tabs. All SQL is parameterized and Angular escapes rendered text.

`GET /api/workload` returns the unassigned count and, per officer, open claims, claims awaiting information, the oldest open submission, decisions, settlements, and average hours from submission to decision. Open counts read the `claims` table and are current. Decision figures read the Kafka-projected timeline and can briefly lag. Seed decisions happen at startup, so their average is close to zero hours.

For claim creation, send an `Idempotency-Key` of 1 to 128 ASCII letters, digits, dots, underscores, or hyphens. Retrying the same claim data with the same key and claimant returns HTTP 201 with the existing claim's latest state. Using the key for different data returns 409. The key is retained for the life of the claim. Clients that omit it create a new claim on each successful request. The Angular form keeps its key for retries of the same draft in the current session.

Attachment uploads return 400 for unsafe filenames or empty files, 413 above the size limit, and 415 for unsupported extensions, incompatible media types, or invalid PDF headers or UTF-8 text. Authorized downloads use a safe basename and are served as attachments with sniffing and caching disabled. The checks validate format and size. Document scanning is outside the demo.

## Tests

```sh
cd backend
mvn test
```

The integration suite starts an embedded Kafka broker and in-memory H2. It exercises HTTP submission, access checks, information exchange, decisions, audit projection, replay, and decimal exposure calculations. It also checks that simultaneous settle and reject requests yield one success, one conflict, and one Kafka decision, and that a failed outbox insert rolls back the decision. Run `npm ci && npm run build` from `frontend/` to validate the Angular production build.

## Out of Scope / Cut for Time

- Real authentication, staff provisioning, market entitlements, and SSO. Demo identities are selectable by request header.
- Real policy lookup, fraud checks, payment execution, notifications, and FX conversion.
- Reassignment, release, team or market queues, SLA targets, pagination, document scanning, and retention. Each claim stores only its latest information request, response, and attachment. The timeline retains transition metadata.
- Horizontal scaling, broker redundancy, schema registry, dead-letter handling, migrations, and administrative replay tooling. Use synthetic data in this single-instance demo.
