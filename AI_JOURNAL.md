# AI journal

**Tools:** Codex built the first version, ran the audit and did the hardening (sessions 1–4). Claude Code reviewed the result against the brief, added pick-up and workload, and split the commits (sessions 5–7).
**Time:** about 3 hours in total.

The **Log** is in time order: what I asked, what the AI proposed, and what I accepted, challenged or overrode. Key prompt lines are quoted as I typed them. The full Codex prompts are in the [appendix](#appendix-full-codex-prompts). The **Decision summary** at the bottom lists every design decision with links to the code.

## Log

### Session 1: Codex kickoff and build (`06dece8`, `c2af1de`, `828bb35`)

**Asked:** I set the architecture and the limits myself before any code was written:

> Build a pragmatic, locally runnable MVP … Do NOT over-engineer or scaffold half-finished microservices.
> Use a **modular monolith** … rather than distributed microservices
> Before writing code, output a concise file/module plan and ask me to confirm if any major assumption is risky.
> Flag any security, concurrency, or data-integrity shortcuts you take so I can verify or override them

Then: "give me a plan that you going to do, especially ur logic and workflow". I wanted to see the plan before any code.

**Accepted:**
- A database outbox instead of sending to Kafka inside the request, so a claim and its event commit together.
- The staff queue reads the transactional `claims` table. Kafka feeds only the timeline and the exposure figures.
- Fixed demo identities, with role and ownership checks on the server.
- Exposure grouped by market and currency, with no invented FX rates.

**Challenged or overrode:**
- **A successful image build is not verification.** I had the AI run the backend tests and walk the browser flow separately.
- **Host port 8080 was already in use.** I moved the API to 18080.
- **The Kafka CLI readiness check was slow.** I replaced it with a TCP check.

### Session 2: Codex audit, no code changes (`0641a5f`)

**Asked:**

> Audit my repo … Do NOT modify code or docs yet. Report exact file paths, code evidence, and pass/fail verdicts
> … flag any journal claims that lack commit/file proof.

**Why:** I did not want to rely on the AI's own summary of what it had built, so I asked for evidence and a verdict for each item.

**Result:** [REPOSITORY_AUDIT.md](REPOSITORY_AUDIT.md) found:
- **P1:** no concurrent decision test.
- **P1:** no settlement or payment totals.
- **P2:** no outbox rollback test.
- **P2:** the journal said little about AI suggestions I challenged.
- **P3:** the branch name was missing from the setup docs.

### Session 3: Codex post-audit cleanup (`8425bcb`)

**Asked:** "execute the highest-ROI post-audit cleanup … Keep changes tight and do not refactor unrelated code". I also told it to keep the journal to real files and commits: "no fabricated verification artifacts".

**Accepted:** a concurrent settle-versus-reject test, and a test that forces an outbox insert to fail.

**Challenged:** a 409 from two calls made one after the other does not prove the row lock works, and a mocked publisher does not prove rollback. The tests had to use two overlapping HTTP decisions and a real H2 insert failure.

**Overrode the audit:** I did not build what it marked as P1, settlement and paid totals. I documented them as out of scope instead. The brief asks for open liability exposure, and a payment ledger is a separate domain that would have taken the time budget.

**Result:** 7 tests, 0 failures.

### Session 4: Codex hardening (`9509e95`)

**Asked:**

> apply only these targeted, low-risk improvements without refactoring the core modular monolith architecture

The prompt then listed:
- an Idempotency-Key on claim creation
- duplicate-version Kafka edge cases
- upload validation
- correlation IDs
- reset and smoke-check scripts

**Accepted:**
- A database unique index on (claimant, key) instead of keeping retry state in application memory. Reusing a key with different data returns 409.
- Checks on the file bytes, not only on the filename.
- A reset script with a preview and an `-Apply` flag, instead of an API endpoint that deletes claims.

**Challenged:** keeping retry state in memory, and trusting the filename and content type sent by the caller.

**Known limit:** the projection assumes a single consumer worker. This is documented.

**Result:** 10 tests passed and the Angular production build succeeded. This work was left uncommitted. It was committed as-is in session 7, and that commit has no Claude co-author line.

### Session 5: Claude Code review against the brief

**Asked:** "help me to check it is fullfill the requirement, and give me suggestion what to enhance. and tell me the whole workflow and logic. help check the ai jornal as well"

**AI found:**
- Staff cannot pick up a claim.
- The workload view has no team or performance figures.
- One Angular component serves both roles.
- There is no OpenAPI contract.
- The commit history is a bulk dump.
- `REPOSITORY_AUDIT.md` is out of date.
- This journal reads as written afterwards.

**I chose:** "ok pick up action, and workload endpoint". The brief names both of these directly. The route split, OpenAPI and a notification consumer stay on the next-steps list.

### Session 6: Claude Code, pick-up and team workload (`f91118f`)

**Accepted:**
- Pick-up is a versioned `claim.assigned` event that goes through the outbox, not a silent column update, so the audit timeline shows who took each claim.
- Another officer who tries to act on a claim that is not theirs gets 409.
- Workload reads open counts from `claims` and decision figures from the Kafka timeline, which shows the sync and async split in one screen.

**Deferred:** reassignment, release, and SLA targets.

**AI mistakes caught:**
- `List.of(...).contains(null)` throws an error, so a missing actor header would have returned 500 instead of 401. This was caught before the tests ran.
- The first test run failed. The new test left an HKD claim open in the shared H2 database, which broke another test's exact-exposure check. I asked for the root cause, not a retry. The fix: the test closes its own claim. 11 tests pass.

**Layout:** the browser screenshot showed the team table wrapping, and then overflowing, inside a narrow panel. It now has its own full-width row.

**Verification:** a separate Compose stack on other ports with fresh volumes, so the walkthrough data stayed untouched. The browser and API confirmed:
- pick-up works
- another officer gets 409
- a claimant gets 403

### Session 7: Claude Code commits and evidence (`8988d89`, `33160b0`)

**Asked:** split the uncommitted work into logical commits.

**Overrode:** the AI's first approach sorted diff hunks into commits by keyword and misfiled several in both directions. Instead it rebuilt the files as they were before the session, checked that the staged diff matched file by file, and tested that snapshot (10 tests, Angular build) before committing.

**Corrected:** "that code was mine too". The first commit (`9509e95`) is my session-4 work, so it carries no Claude co-author line.

**Overrode:** the Playwright output was git-ignored by default.

> the playwright file no nd to gitignore, can upload, but those credential need to gitignore

Snapshots, screenshots and console logs are committed as evidence. Before committing, the AI scanned them and found only localhost and synthetic data. `.env` files, keys, browser auth state, cookies and HAR files are ignored.

### Session 8: Claude Code, this journal

**Asked:** rebuild this journal from my Codex prompts and the Claude Code session, as a log plus a decision summary.

**Caught:** the old summary row "Command and event identity" still said a retried create could produce a second claim. That stopped being true in `9509e95`. Fixed below.

### Session 9: Claude Code, edit and withdraw before pick-up

**Asked:** "make the claim is able to edit and delete when submitted before it proceed to next status (it is valid when a insurance claim progress?)". Partway through I added: "rmb do validation for each input, especially to prevent from security attack".

**AI pushed back on delete:** insurers do not delete claims. Records are kept for audit, regulators, and fraud checks, and the industry action is a *withdrawal*. In this codebase a hard delete would also leave the `claim.submitted` event in Kafka and the exposure row still counting the claim as open.

**I chose:**
- Withdraw over delete.
- Changes allowed only while the claim is `SUBMITTED` **and nobody has picked it up**, so an officer never reviews details that change underneath them.

**Accepted:**
- Amend and withdraw take the same row lock as pick-up and emit `claim.amended` and `claim.withdrawn` through the outbox, so exposure updates with no new projection code.
- Market cannot be amended because it fixes the currency; a wrong market means withdraw and re-submit.

**Validation:**
- Typed UUID path IDs.
- Body records that bind only their declared fields, so a `status` or `assigneeRef` sent by the client is ignored.
- Amount and length bounds.
- 403 for staff and 404 for another claimant, so the claim's existence is not revealed.
- A new rule that rejects control characters (null bytes, terminal escapes) in **every** free-text field, not just the new ones.

**AI mistake caught:** adding the `WITHDRAW` action broke compilation of the existing `act()` switch. That surfaced on the first test run, and the fix makes that path refuse explicitly. The workload SQL, the smoke check, and the UI's open-claim filter also hard-coded the closed statuses and needed `WITHDRAWN` added.

**Verified:**
- 14 tests pass: 10 integration and 4 unit.
- The Angular build succeeds.
- On a separate stack: the edit moved HKD exposure from 18,200 to 16,500, the withdrawn THB claim left exposure, the unassigned count went from 4 to 3, and an edit on a picked-up claim returned 409.

## Decision summary

Each row links to the code that implements it. The Log above has the story behind each one.

| Decision | AI proposal reviewed or overridden | Outcome and reasoning | Evidence |
| --- | --- | --- | --- |
| MVP scope | Considered splitting motor and property into separate services. | Kept one deployable and one workflow. The demo needs to show both lines with the same transition rules and one local startup. | Backend `06dece8`, Angular and Compose `c2af1de` |
| REST and Kafka boundary | Considered serving staff queue reads from Kafka projections. | Kept the queue on the transactional claim row for current decisions. Kafka projects the timeline and exposure. | [ClaimRepository.java](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java), [ADR.md](ADR.md) |
| Demo identity | Considered full authentication and role provisioning. | Used fixed demo identities plus server-side role and ownership checks. A caller with local access can choose any demo identity, so use synthetic data. | [DemoIdentity.java](backend/src/main/java/demo/chubb/claims/claims/DemoIdentity.java), [ClaimRepository.java](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java) |
| Liability reporting | Considered one converted APAC total and extra settlement and payment aggregates. | Kept open estimates grouped by market and currency. FX rates, actual settlement amounts, paid totals, and payment records are outside the slice. | [ExposureProjection.java](backend/src/main/java/demo/chubb/claims/exposure/ExposureProjection.java), [README.md](README.md#architecture) |
| Event publication | Considered sending directly to Kafka inside the command handler. | Used one topic and a database outbox. A claim and its pending event can commit together, and the publisher can retry delivery after a broker outage. | [ClaimService.java](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java), [ClaimMessaging.java](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java), `06dece8` |
| Information requests | Considered a document service with attachment history. | Kept the latest response and attachment on the claim. The demo checks size and filename, enforces access on download, and defers scanning and retention. | [ClaimsController.java](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java), [application.yml](backend/src/main/resources/application.yml), [ClaimRepository.java](backend/src/main/java/demo/chubb/claims/claims/ClaimRepository.java) |
| Command and event identity | Considered treating the HTTP correlation ID as a command idempotency key. | Used it for tracing only. Row locking orders competing workflow decisions, and the consumer deduplicates by event UUID. Retried creates are handled by the separate `Idempotency-Key` header (see the retry row). | [ClaimService.java](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java), [ClaimMessaging.java](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java), [ADR.md](ADR.md) |
| Walkthrough | Considered a feature list alone. | Documented both roles, allowed transitions, and the point at which Kafka updates become visible so the panel can follow one claim. | [README.md](README.md#walkthrough), [ADR.md](ADR.md#workflow), `828bb35` |
| Local data isolation | Considered sharing the full-stack broker during source development. | Documented a separate Compose project so the source-run H2 database has its own broker history and consumer offsets. | [README.md](README.md#run-from-source), `828bb35` |
| Compose startup | Overrode the original host API port 8080 after a bind conflict. Replaced a slow Kafka CLI readiness probe with a TCP probe. | Used host port 18080 and checked the actual claim flow through Kafka in the local browser walkthrough. The TCP probe checks listener readiness. | [compose.yaml](compose.yaml), `c2af1de` |
| Initial verification | Challenged using a successful image build as proof of workflow verification. | Ran the backend suite and exercised the browser flow separately. The session recorded five backend passes, a production Angular build, attachment upload and download, role visibility, four timeline entries, and PHP open exposure returning from 94,621.25 to 94,500.00 after settlement. Git carries the tests and build recipe. The browser run and its output were session-local. | [ClaimsIntegrationTest.java](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java), [frontend/Dockerfile](frontend/Dockerfile), `828bb35` |
| Post-audit verification | Challenged relying on sequential 409 assertions or a mocked publisher failure. | Added overlapping HTTP decisions with observable database contention and a real H2 outbox insert failure. The race checks Kafka records. The failure case checks the persisted claim and retries after removing the constraint. | [ClaimsIntegrationTest.java](backend/src/test/java/demo/chubb/claims/ClaimsIntegrationTest.java), `8425bcb`. Maven in the Java 21 container reported 7 tests, 0 failures, 0 errors, and 0 skipped. |
| Retry and Kafka edge guards | Challenged keeping retry state in application memory and letting duplicate claim versions reach a constraint error. | H2 keeps one claim per claimant and key. Changed data returns 409. Kafka retains the first event for a claim version and logs a conflicting UUID. The projection still assumes a single worker. | [schema.sql](backend/src/main/resources/schema.sql), [ClaimService.java](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java), [ClaimMessaging.java](backend/src/main/java/demo/chubb/claims/messaging/ClaimMessaging.java), `9509e95` |
| Attachment and tracing checks | Challenged relying on filenames and caller-provided content types alone. | Added byte and size checks, guarded download headers, and correlation IDs that appear on API responses and in logs. Format checks leave document scanning outside the demo. | [ClaimAttachments.java](backend/src/main/java/demo/chubb/claims/claims/ClaimAttachments.java), [CorrelationFilter.java](backend/src/main/java/demo/chubb/claims/claims/CorrelationFilter.java), `9509e95` |
| Demo reproducibility | Considered an API endpoint that deletes claims. | Kept reset at the Compose boundary with a preview and explicit apply flag. Added read-only checks against the API, timeline, and exposure so the smoke run leaves the queue intact. | [reset-demo.ps1](scripts/reset-demo.ps1), [smoke-check.ps1](scripts/smoke-check.ps1), `9509e95` |
| Pick-up and team workload | Accepted pick-up as a versioned `claim.assigned` event and an assignee guard on staff actions. | The audit records who took each claim, and other officers get 409. Workload combines open counts from `claims` with decision figures from the Kafka timeline. Reassignment, release, and SLA targets are deferred. | [ClaimService.java](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java), [WorkloadReport.java](backend/src/main/java/demo/chubb/claims/workload/WorkloadReport.java), `f91118f`. Maven: 11 tests, 0 failures |
| Claimant edit and withdraw | Asked for edit and delete. The AI challenged delete: insurers keep claim records, and a hard delete would orphan published events and open exposure. | Withdraw is a closed status. Edit and withdraw are allowed only while the claim is submitted and unassigned, under the pick-up row lock. Every free-text field rejects control characters. | [ClaimService.java](backend/src/main/java/demo/chubb/claims/claims/ClaimService.java), [ClaimStatus.java](backend/src/main/java/demo/chubb/claims/workflow/ClaimStatus.java), [ClaimsController.java](backend/src/main/java/demo/chubb/claims/claims/ClaimsController.java). Maven: 14 tests, 0 failures |
| Browser evidence and credentials | Playwright output was git-ignored wholesale. I overrode that. | Snapshots, screenshots, and console logs are committed as verification evidence. Env files, keys, browser auth state, cookies, and HAR captures stay ignored. | [.gitignore](.gitignore), [.playwright-mcp/.gitignore](.playwright-mcp/.gitignore), `33160b0` |

## Appendix: full Codex prompts

<details>
<summary>Session 1: kickoff</summary>

```text
Build a pragmatic, locally runnable MVP for the Chubb APAC motor & property claims platform (3–5 hour sprint budget). Do NOT over-engineer or scaffold half-finished microservices.

### Mandatory Constraints
- Backend:  Java/Spring Boot.
- Messaging: REST/HTTP + Kafka (via Docker Compose). Keep event schemas simple and explicit.
- Frontend: Single Angular app serving two role-based views (Claimant & Claims Staff/Manager).
- Repo hygiene: Make small, logical commits as you build.
- AI Journal: Maintain `AI_JOURNAL.md` as you go — log prompts/requests, what you accepted, what you challenged/overrode, and 1-line reasoning.

### Architecture Decision (Default Unless Challenged)
- Use a **modular monolith** (clear internal modules: `claims`, `workflow`, `exposure`, `messaging`) rather than distributed microservices, and explain why in `README.md`.
- **REST/HTTP:** synchronous commands/queries (create claim, fetch claim/queue, upload/submit extra info, approve/reject decision, auth/role check).
- **Kafka:** async domain events (`claim.submitted`, `claim.info_requested`, `claim.decided`) driving read-model projections / liability exposure counters / audit log.

### Scope: One Thin Vertical Slice First
1. **Backend & DB:**
   - Core entities: `Claim` (market/region, line: motor/property, status, estimatedAmount, claimantRef, assigneeRef), `ClaimEvent`/audit log, `InfoRequest` (optional/lightweight), liability exposure summary query.
   - State machine validation (prevent invalid transitions, e.g., settling an already rejected claim).
   - Seed 5–10 realistic APAC claims across markets/currencies (store currency explicitly; don't silently fake FX unless noted).
   - Idempotency/correlation IDs on Kafka consumers; basic unit/integration tests on state transitions & exposure math.
2. **Frontend (Angular):**
   - Simple role switcher or auth stub (`CLAIMANT` vs `STAFF`).
   - Claimant view: submit claim, view status timeline, respond to info request, see decision.
   - Staff/Manager view: claim queue, claim detail + settle/reject action, basic workload & open liability exposure cards.
3. **Docs (`README.md` + `ADR.md`):**
   - Local startup instructions (`docker compose up` + commands).
   - Explicit "Out of Scope / Cut for Time" list.
   - Trade-off notes for the walkthrough (why modular monolith, REST vs Kafka split, concurrency/consistency caveats).

### Working Rules for You
- Before writing code, output a concise file/module plan and ask me to confirm if any major assumption is risky.
- Keep diffs tight; avoid unrequested dependencies or boilerplate bloat.
- Flag any security, concurrency, or data-integrity shortcuts you take so I can verify or override them in `AI_JOURNAL.md`.
-use the relevant skill to develop and testing

-give me a plan that you going to do, especially ur logic and workflow
```

</details>

<details>
<summary>Session 2: audit</summary>

```text
Audit my repo at D:\JOC PROJECT\chubb-apac-claims-mvp on branch claims-mvp. Do NOT modify code or docs yet. Report exact file paths, code evidence, and pass/fail verdicts for:
1. Tests: list the 5 backend tests and what each asserts (state machine, lock/conflict, duplicate Kafka event, stale event, exposure math).
2. Queue vs Kafka: confirm whether the queue endpoint reads the transactional claims table directly or a Kafka projection, and flag any mismatch with my README/explanation.
3. Exposure math: check whether settlement releases open reserve while tracking settled/paid totals separately.
4. Outbox & Kafka guards: verify pending event write is inside the same @Transactional boundary, and check real deduplication + ordering/version guards (not TODOs).
5. Config & docs parity: grep for 18080, 4200, claims-mvp, and Kafka topic names across docker-compose.yml, Angular env files, README.md, and ADR.md.
6. Git vs AI_JOURNAL.md: run git log --stat -n 5 and flag any journal claims that lack commit/file proof.
7. Cold-start & reset: confirm docker compose up --build -d startup commands and any reset/reseed step for the synthetic settled claim.
```

</details>

<details>
<summary>Session 3: post-audit cleanup</summary>

```text
Using REPOSITORY_AUDIT.md as the checklist, execute the highest-ROI post-audit cleanup on branch claims-mvp at D:\JOC PROJECT\chubb-apac-claims-mvp. Keep changes tight and do not refactor unrelated code.

1. High-signal backend tests (P1/P2):
   - Add a concurrent decision test (simultaneous settle vs reject on the same claim: exactly one succeeds, one gets 409, final status is terminal, one decision event is emitted).
   - Add an outbox rollback test (force failure on claim_outbox insert and verify the claim mutation rolls back).
   - Run the backend test suite and report exact pass/fail output.

2. Minimal docs & journal polish (P2/P3):
   - Update README.md to mention branch claims-mvp, compose.yaml (not docker-compose.yml), and the destructive reset command (docker compose down -v) for the synthetic settled claim.
   - Update ADR.md or README.md with a clear note that open reserve release is implemented, while settled/paid totals and a payment ledger are intentionally out of scope for the MVP.
   - Refine AI_JOURNAL.md so each entry includes concrete AI proposals challenged/overrode, brief reasoning, and accurate references to actual files/commits (no fabricated verification artifacts).

3. Final verification summary:
   - Check git status and git diff --stat.
   - Output a short "Walkthrough Readiness" list: what is now verified by tests, what remains an intentional MVP cut, and 3 "why not X?" answers for the panel.
```

</details>

<details>
<summary>Session 4: hardening</summary>

```text
On branch claims-mvp at D:\JOC PROJECT\chubb-apac-claims-mvp, apply only these targeted, low-risk improvements without refactoring the core modular monolith architecture:

1. Idempotency & edge guards:
   - Add Idempotency-Key support (or a documented, DB-backed guard) for claim creation so retries do not create duplicate claims.
   - Review ClaimMessaging/ExposureProjection for duplicate-version/different-event-UUID edge cases and document any remaining single-instance assumptions.

2. Upload & API validation:
   - Harden attachment upload/download validation (filename sanitization, size/type limits, clear error codes) and verify correlation ID echo in responses/logs.

3. Demo hygiene & reproducibility:
   - Add a small, safe reset/reseed helper or script (and update README.md) for clearing synthetic walkthrough claims, plus a minimal smoke-check script covering API + projections.
   - Add/update tests for the new idempotency and validation paths, run the backend test suite and Angular production build, and report exact results plus git status/diff --stat.
```

</details>
