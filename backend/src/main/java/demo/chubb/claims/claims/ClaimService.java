package demo.chubb.claims.claims;

import demo.chubb.claims.messaging.ClaimEvent;
import demo.chubb.claims.messaging.ClaimMessaging;
import demo.chubb.claims.workflow.ClaimStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
                        String description, UUID correlationId) {
        actor.require(DemoIdentity.Role.CLAIMANT);
        Claim claim = new Claim(UUID.randomUUID(), market, market.currency(), line, ClaimStatus.SUBMITTED,
                amount.setScale(2), actor.ref(), null, description, null, null, null, null, 1, Instant.now());
        claims.insert(claim);
        messaging.enqueue(ClaimEvent.from(claim, ClaimEvent.SUBMITTED, actor.ref(), correlationId));
        return claim;
    }

    @Transactional
    public Claim act(UUID id, DemoIdentity actor, ClaimStatus.Action action, String note,
                     ClaimRepository.Attachment attachment, UUID correlationId) {
        actor.require(action == ClaimStatus.Action.PROVIDE_INFO ? DemoIdentity.Role.CLAIMANT : DemoIdentity.Role.STAFF);
        ClaimStatus next = claims.get(id, actor, true).status().transition(action);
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
        };
        claims.updateStatus(id, next, Instant.now());
        Claim updated = claims.get(id, actor, false);
        messaging.enqueue(ClaimEvent.from(updated, eventType, actor.ref(), correlationId));
        return updated;
    }
}
