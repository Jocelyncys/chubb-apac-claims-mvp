package demo.chubb.claims.exposure;

import demo.chubb.claims.messaging.ClaimEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

@Component
public class ExposureProjection {
    private final JdbcTemplate db;

    ExposureProjection(JdbcTemplate db) {
        this.db = db;
    }

    public void apply(ClaimEvent event) {
        // The broker runs a single partition and one projection worker. Older snapshots are audit-only.
        List<Long> current = db.queryForList("SELECT claim_version FROM claim_exposure WHERE claim_id = ?",
                Long.class, event.claimId());
        if (!current.isEmpty() && current.getFirst() >= event.claimVersion()) {
            return;
        }
        db.update("""
                MERGE INTO claim_exposure (claim_id, claim_version, market, currency, estimated_amount, is_open)
                KEY (claim_id) VALUES (?, ?, ?, ?, ?, ?)
                """, event.claimId(), event.claimVersion(), event.market().name(), event.currency(),
                event.estimatedAmount(), event.status().isOpen());
    }

    public List<Exposure> summary() {
        return db.query("""
                SELECT market, currency, COUNT(*) AS open_count, SUM(estimated_amount) AS total
                FROM claim_exposure WHERE is_open = TRUE GROUP BY market, currency ORDER BY market, currency
                """, (rs, row) -> new Exposure(rs.getString("market"), rs.getString("currency"),
                rs.getLong("open_count"), rs.getBigDecimal("total")));
    }

    public record Exposure(String market, String currency, long openCount, BigDecimal amount) {}
}
