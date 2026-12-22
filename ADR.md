# ADR 001 · Modular monolith and asynchronous projections

**Status** Accepted for the local MVP

## Context and decision

The sprint needs one visible transaction path across both roles, durable local state, and a real Kafka boundary. Use one Spring Boot deployable with JDBC and H2, one Angular app, and one single-node Kafka broker in Compose.

| Module | Responsibility |
| --- | --- |
| `claims` | Claim data, demo identity, HTTP endpoints, and transaction orchestration |
| `workflow` | Permitted transitions and open or closed status |
| `messaging` | Transactional outbox, Kafka publisher and listener, and append-only timeline metadata |
| `exposure` | Latest claim snapshot and liability counts and sums per market and currency |
| `workload` | Open work per officer from the claims table, and decision counts and cycle time from the projected timeline |

REST serves commands and authoritative claim reads. Kafka distributes committed transition snapshots to update the audit and exposure read models. One deployment keeps state validation and outbox writes in the same transaction and avoids service-to-service workflow calls.

## Workflow

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: Claimant submits
    SUBMITTED --> INFO_REQUESTED: Staff requests information
    INFO_REQUESTED --> INFO_PROVIDED: Claimant responds
    INFO_PROVIDED --> INFO_REQUESTED: Staff requests more information
    SUBMITTED --> SETTLED: Staff settles
    INFO_PROVIDED --> SETTLED: Staff settles
    SUBMITTED --> REJECTED: Staff rejects
    INFO_PROVIDED --> REJECTED: Staff rejects
    SUBMITTED --> WITHDRAWN: Claimant withdraws before pick-up
    SETTLED --> [*]
    REJECTED --> [*]
    WITHDRAWN --> [*]
```

A database row lock serializes competing workflow commands for each claim. Assignment is separate from status: picking up a claim bumps its version and emits `claim.assigned` so the audit records who took it. Once assigned, only that officer can request information or decide.

Before pick-up, the claimant can amend the line, estimate, and description, or withdraw. Both take the same row lock as pick-up, so an officer never reviews details that change underneath them. Withdrawal closes the claim instead of deleting it, keeping the record for audit and letting the projection release the estimate through the normal event path. A hard delete would leave published events and an open exposure row behind.

## Event contract

Topic `claims.events.v1` has one partition, with the canonical claim UUID string as key. Events carry UTC timestamps and contain no free-text claim descriptions, correspondence, or attachments.

| eventType | Emitted when |
| --- | --- |
| `claim.submitted` | A claimant creates a claim |
| `claim.assigned` | A staff member picks up an unassigned claim. Status is unchanged and the claim version increases |
| `claim.amended` | The claimant changes the line, estimate, or description before pick-up. The new estimate replaces the old one in exposure |
| `claim.withdrawn` | The claimant withdraws before pick-up. Status is `WITHDRAWN` and the estimate leaves open exposure |
| `claim.info_requested` | Staff requests information |
| `claim.info_provided` | The claimant responds |
| `claim.decided` | Staff settles or rejects a claim, as indicated by `status` |

Example value:

```json
{
  "eventId": "f39b4236-ed1e-4e73-9fb7-bad713f906c8",
  "correlationId": "15028ab1-3b54-4f2c-b196-bcdc4d48ceeb",
  "claimId": "42716bca-f561-41fa-b7f5-21ef3d7df2bb",
  "claimVersion": 1,
  "eventType": "claim.submitted",
  "status": "SUBMITTED",
  "market": "SG",
  "currency": "SGD",
  "estimatedAmount": 12450.00,
  "actorRef": "maya-tan",
  "occurredAt": "2026-12-22T03:30:00Z"
}
```

## Consistency and operating limits

- The publisher removes an outbox row after Kafka acknowledges delivery. A crash between acknowledgement and deletion can resend the same event. The consumer checks the event UUID and commits the audit record and exposure snapshot atomically before acknowledging the Kafka offset.
- The first recorded event for a claim version wins. A later event UUID for that version is logged with its correlation ID and skipped. Exposure upserts only a newer claim version, so an older unseen version can fill an audit gap without reopening exposure.
- The outbox and projections assume one application instance, one database, one scheduled publisher, and one Kafka partition consumed by a single worker. The audit constraints back the consumer checks. Multiple publishers or parallel projection writes would require coordinated row claiming and an atomic version check.
- REST workflow commands lock the current claim. Creation optionally uses an H2 unique index on claimant and idempotency key. A concurrent retry waits for the winning insert and returns the existing claim when its submission fields match. The claim row and outbox still commit together. Correlation IDs trace each attempt independently.
- The workload and claim status are authoritative, while exposure and audit may lag during broker downtime. The UI polls once every three seconds. If rebuilding the demo from scratch, reset Kafka and H2 together. A single-broker deployment has no redundancy or automated reconciliation.
- The demo assumes trusted local Kafka producers. It has no schema registry, explicit dead-letter topic, or operator retry controls. Kafka and the database volumes are local plaintext stores. Use synthetic data, reset both stores for a fresh demo, and see the [AI journal](AI_JOURNAL.md) for the security and data shortcuts.
