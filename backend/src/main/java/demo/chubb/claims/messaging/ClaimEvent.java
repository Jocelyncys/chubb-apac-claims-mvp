package demo.chubb.claims.messaging;

import demo.chubb.claims.claims.Claim;
import demo.chubb.claims.workflow.ClaimStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ClaimEvent(
        UUID eventId, UUID correlationId, UUID claimId, long claimVersion, String eventType,
        ClaimStatus status, Claim.Market market, String currency, BigDecimal estimatedAmount,
        String actorRef, Instant occurredAt
) {
    public static final String SUBMITTED = "claim.submitted";
    public static final String ASSIGNED = "claim.assigned";
    public static final String AMENDED = "claim.amended";
    public static final String WITHDRAWN = "claim.withdrawn";
    public static final String INFO_REQUESTED = "claim.info_requested";
    public static final String INFO_PROVIDED = "claim.info_provided";
    public static final String DECIDED = "claim.decided";

    public static ClaimEvent from(Claim claim, String type, String actorRef, UUID correlationId) {
        return new ClaimEvent(UUID.randomUUID(), correlationId, claim.id(), claim.version(), type, claim.status(),
                claim.market(), claim.currency(), claim.estimatedAmount(), actorRef, claim.updatedAt());
    }
}
