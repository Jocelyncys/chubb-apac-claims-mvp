package demo.chubb.claims.claims;

import demo.chubb.claims.workflow.ClaimStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Claim(
        UUID id, Market market, String currency, Line line, ClaimStatus status,
        BigDecimal estimatedAmount, String claimantRef, String assigneeRef, String description,
        String infoRequest, String infoResponse, String decisionReason, String attachmentName,
        long version, Instant updatedAt
) {
    public enum Line { MOTOR, PROPERTY }

    public enum Market {
        SG("SGD"), MY("MYR"), AU("AUD"), HK("HKD"), TH("THB"), PH("PHP");

        private final String currency;

        Market(String currency) {
            this.currency = currency;
        }

        public String currency() {
            return currency;
        }
    }
}
