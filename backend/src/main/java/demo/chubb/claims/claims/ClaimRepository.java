package demo.chubb.claims.claims;

import demo.chubb.claims.workflow.ClaimStatus;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class ClaimRepository {
    private static final String SELECT = """
            SELECT id, market, currency, line, status, estimated_amount, claimant_ref, assignee_ref,
                   description, info_request, info_response, decision_reason, attachment_name, version, updated_at
            FROM claims
            """;

    private static final RowMapper<Claim> CLAIM = (rs, row) -> new Claim(
            rs.getObject("id", UUID.class), Claim.Market.valueOf(rs.getString("market")), rs.getString("currency"),
            Claim.Line.valueOf(rs.getString("line")), ClaimStatus.valueOf(rs.getString("status")),
            rs.getBigDecimal("estimated_amount"), rs.getString("claimant_ref"), rs.getString("assignee_ref"),
            rs.getString("description"), rs.getString("info_request"), rs.getString("info_response"),
            rs.getString("decision_reason"), rs.getString("attachment_name"), rs.getLong("version"),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private final JdbcTemplate db;

    ClaimRepository(JdbcTemplate db) {
        this.db = db;
    }

    boolean isEmpty() {
        return db.queryForObject("SELECT COUNT(*) FROM claims", Long.class) == 0;
    }

    List<Claim> list(DemoIdentity identity) {
        String order = " ORDER BY updated_at DESC, id";
        if (identity.role() == DemoIdentity.Role.STAFF) {
            return db.query(SELECT + order, CLAIM);
        }
        return db.query(SELECT + " WHERE claimant_ref = ?" + order, CLAIM, identity.ref());
    }

    Claim get(UUID id, DemoIdentity identity, boolean lock) {
        return db.query(SELECT + " WHERE id = ?" + (lock ? " FOR UPDATE" : ""), CLAIM, id).stream()
                .filter(claim -> identity.role() == DemoIdentity.Role.STAFF || claim.claimantRef().equals(identity.ref()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Claim not found"));
    }

    Optional<Claim> findByIdempotencyKey(String claimant, String key) {
        return db.query(SELECT + " WHERE claimant_ref = ? AND idempotency_key = ?", CLAIM, claimant, key)
                .stream().findFirst();
    }

    void insert(Claim claim, String idempotencyKey) {
        db.update("""
                INSERT INTO claims (id, market, currency, line, status, estimated_amount, claimant_ref,
                    description, version, updated_at, idempotency_key) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, claim.id(), claim.market().name(), claim.currency(), claim.line().name(),
                claim.status().name(), claim.estimatedAmount(), claim.claimantRef(), claim.description(),
                claim.version(), timestamp(claim.updatedAt()), idempotencyKey);
    }

    void amend(UUID id, Claim.Line line, BigDecimal amount, String description) {
        db.update("UPDATE claims SET line = ?, estimated_amount = ?, description = ? WHERE id = ?",
                line.name(), amount, description, id);
    }

    void assign(UUID id, String assignee) {
        db.update("UPDATE claims SET assignee_ref = ? WHERE id = ?", assignee, id);
    }

    void requestInfo(UUID id, String assignee, String note) {
        db.update("""
                UPDATE claims SET assignee_ref = ?, info_request = ?, info_response = NULL,
                    attachment_name = NULL, attachment_content = NULL WHERE id = ?
                """, assignee, note, id);
    }

    void provideInfo(UUID id, String note, Attachment attachment) {
        db.update("UPDATE claims SET info_response = ?, attachment_name = ?, attachment_content = ? WHERE id = ?",
                note, attachment == null ? null : attachment.name(), attachment == null ? null : attachment.content(), id);
    }

    void decide(UUID id, String assignee, String note) {
        db.update("UPDATE claims SET assignee_ref = ?, decision_reason = ? WHERE id = ?", assignee, note, id);
    }

    void updateStatus(UUID id, ClaimStatus status, Instant now) {
        db.update("UPDATE claims SET status = ?, version = version + 1, updated_at = ? WHERE id = ?",
                status.name(), timestamp(now), id);
    }

    Attachment attachment(UUID id, DemoIdentity identity) {
        return db.query("""
                SELECT attachment_name, attachment_content FROM claims WHERE id = ? AND attachment_name IS NOT NULL
                AND (? OR claimant_ref = ?)
                """, (rs, row) -> new Attachment(rs.getString(1), rs.getBytes(2)), id,
                identity.role() == DemoIdentity.Role.STAFF, identity.ref()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found"));
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    record Attachment(String name, byte[] content) {}
}
