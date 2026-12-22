package demo.chubb.claims.claims;

import demo.chubb.claims.messaging.ClaimEvent;
import demo.chubb.claims.messaging.ClaimMessaging;
import demo.chubb.claims.workflow.ClaimStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
class ClaimService {
    private final ClaimRepository claims;
    private final ClaimMessaging messaging;

    ClaimService(ClaimRepository claims, ClaimMessaging messaging) {
        this.claims = claims;
        this.messaging = messaging;
    }

    @Transactional
    public Claim submit(DemoIdentity actor, Claim.Market market, Claim.Line line, BigDecimal amount,
                        String description, UUID correlationId, String idempotencyKey) {
        actor.require(DemoIdentity.Role.CLAIMANT);
        if (idempotencyKey != null && !idempotencyKey.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must be 1–128 ASCII letters, digits, dots, underscores or hyphens");
        }
        Claim claim = new Claim(UUID.randomUUID(), market, market.currency(), line, ClaimStatus.SUBMITTED,
                amount.setScale(2), actor.ref(), null, description, null, null, null, null, 1, Instant.now());
        try {
            claims.insert(claim, idempotencyKey);
        } catch (DuplicateKeyException collision) {
            Claim existing = claims.findByIdempotencyKey(actor.ref(), idempotencyKey).orElseThrow(() -> collision);
            // A claimant amendment changes these fields, so a retry after it gets 409 rather than a stale copy.
            if (existing.market() != market || existing.line() != line
                    || existing.estimatedAmount().compareTo(amount) != 0 || !existing.description().equals(description)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used with different claim details");
            }
            return existing;
        }
        messaging.enqueue(ClaimEvent.from(claim, ClaimEvent.SUBMITTED, actor.ref(), correlationId));
        return claim;
    }

    @Transactional
    public Claim amend(UUID id, DemoIdentity actor, Claim.Line line, BigDecimal amount, String description,
                       UUID correlationId) {
        Claim current = lockChangeableByClaimant(id, actor);
        claims.amend(id, line, amount.setScale(2), description);
        claims.updateStatus(id, current.status(), Instant.now());
        Claim updated = claims.get(id, actor, false);
        messaging.enqueue(ClaimEvent.from(updated, ClaimEvent.AMENDED, actor.ref(), correlationId));
        return updated;
    }

    @Transactional
    public Claim withdraw(UUID id, DemoIdentity actor, UUID correlationId) {
        Claim current = lockChangeableByClaimant(id, actor);
        // Withdrawn, not deleted: the record stays for audit and the exposure projection releases the estimate.
        claims.updateStatus(id, current.status().transition(ClaimStatus.Action.WITHDRAW), Instant.now());
        Claim updated = claims.get(id, actor, false);
        messaging.enqueue(ClaimEvent.from(updated, ClaimEvent.WITHDRAWN, actor.ref(), correlationId));
        return updated;
    }

    @Transactional
    public Claim assign(UUID id, DemoIdentity actor, UUID correlationId) {
        actor.require(DemoIdentity.Role.STAFF);
        Claim current = claims.get(id, actor, true);
        if (!current.status().isOpen()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A closed claim cannot be picked up");
        }
        requireUnassignedOrOwnedBy(current, actor);
        if (actor.ref().equals(current.assigneeRef())) {
            return current; // Picking up your own claim again changes nothing and emits no event.
        }
        claims.assign(id, actor.ref());
        claims.updateStatus(id, current.status(), Instant.now());
        Claim updated = claims.get(id, actor, false);
        messaging.enqueue(ClaimEvent.from(updated, ClaimEvent.ASSIGNED, actor.ref(), correlationId));
        return updated;
    }

    @Transactional
    public Claim act(UUID id, DemoIdentity actor, ClaimStatus.Action action, String note,
                     ClaimRepository.Attachment attachment, UUID correlationId) {
        actor.require(action == ClaimStatus.Action.PROVIDE_INFO ? DemoIdentity.Role.CLAIMANT : DemoIdentity.Role.STAFF);
        Claim current = claims.get(id, actor, true);
        ClaimStatus next = current.status().transition(action);
        if (actor.role() == DemoIdentity.Role.STAFF) {
            // An unassigned claim is picked up implicitly by the officer who acts on it.
            requireUnassignedOrOwnedBy(current, actor);
        }
        String eventType = switch (action) {
            case REQUEST_INFO -> {
                claims.requestInfo(id, actor.ref(), note);
                yield ClaimEvent.INFO_REQUESTED;
            }
            case PROVIDE_INFO -> {
                claims.provideInfo(id, note, attachment);
                yield ClaimEvent.INFO_PROVIDED;
            }
            case SETTLE, REJECT -> {
                claims.decide(id, actor.ref(), note);
                yield ClaimEvent.DECIDED;
            }
            case WITHDRAW -> throw new IllegalArgumentException("Withdrawal goes through withdraw()");
        };
        claims.updateStatus(id, next, Instant.now());
        Claim updated = claims.get(id, actor, false);
        messaging.enqueue(ClaimEvent.from(updated, eventType, actor.ref(), correlationId));
        return updated;
    }

    private Claim lockChangeableByClaimant(UUID id, DemoIdentity actor) {
        actor.require(DemoIdentity.Role.CLAIMANT);
        Claim current = claims.get(id, actor, true);
        // Pick-up takes the same row lock, so an officer never reviews details that change underneath them.
        if (current.status() != ClaimStatus.SUBMITTED || current.assigneeRef() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A claim can only be changed or withdrawn before an officer picks it up");
        }
        return current;
    }

    private static void requireUnassignedOrOwnedBy(Claim claim, DemoIdentity actor) {
        if (claim.assigneeRef() != null && !claim.assigneeRef().equals(actor.ref())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Claim is assigned to " + claim.assigneeRef());
        }
    }
}
