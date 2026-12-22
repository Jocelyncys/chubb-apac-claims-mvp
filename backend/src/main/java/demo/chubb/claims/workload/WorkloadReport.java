package demo.chubb.claims.workload;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Open work comes from the transactional claims table, so it is current as soon as a command commits.
 * Decision performance comes from the Kafka-projected timeline, so it can lag the queue briefly.
 */
@Component
public class WorkloadReport {
    private final JdbcTemplate db;

    WorkloadReport(JdbcTemplate db) {
        this.db = db;
    }

    public Workload summary(List<String> team) {
        Map<String, Open> open = new HashMap<>();
        db.query("""
                SELECT c.assignee_ref, COUNT(*) AS open_count,
                       SUM(CASE WHEN c.status = 'INFO_REQUESTED' THEN 1 ELSE 0 END) AS awaiting_info,
                       MIN(s.occurred_at) AS oldest_submitted
                FROM claims c LEFT JOIN claim_events s ON s.claim_id = c.id AND s.claim_version = 1
                WHERE c.status NOT IN ('SETTLED', 'REJECTED', 'WITHDRAWN')
                GROUP BY c.assignee_ref
                """, rs -> {
            open.put(rs.getString("assignee_ref"), new Open(rs.getLong("open_count"), rs.getLong("awaiting_info"),
                    instant(rs.getObject("oldest_submitted", OffsetDateTime.class))));
        });

        Map<String, Decided> decided = new HashMap<>();
        db.query("""
                SELECT d.actor_ref, COUNT(*) AS decided,
                       SUM(CASE WHEN d.status = 'SETTLED' THEN 1 ELSE 0 END) AS settled,
                       AVG(CAST(DATEDIFF('SECOND', s.occurred_at, d.occurred_at) AS DOUBLE PRECISION)) / 3600 AS avg_hours
                FROM claim_events d JOIN claim_events s ON s.claim_id = d.claim_id AND s.claim_version = 1
                WHERE d.event_type = 'claim.decided'
                GROUP BY d.actor_ref
                """, rs -> {
            decided.put(rs.getString("actor_ref"), new Decided(rs.getLong("decided"), rs.getLong("settled"),
                    rs.getObject("avg_hours", Double.class)));
        });

        Open none = new Open(0, 0, null);
        Decided nothing = new Decided(0, 0, null);
        List<Officer> officers = team.stream().map(ref -> {
            Open o = open.getOrDefault(ref, none);
            Decided d = decided.getOrDefault(ref, nothing);
            return new Officer(ref, o.count(), o.awaitingInfo(), o.oldestSubmitted(), d.count(), d.settled(), d.avgHours());
        }).toList();
        Open unassigned = open.getOrDefault(null, none);
        return new Workload(unassigned.count(), unassigned.oldestSubmitted(), officers);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private record Open(long count, long awaitingInfo, Instant oldestSubmitted) {}

    private record Decided(long count, long settled, Double avgHours) {}

    public record Officer(String ref, long open, long awaitingInfo, Instant oldestOpenSubmittedAt,
                          long decided, long settled, Double avgHoursToDecision) {}

    public record Workload(long unassigned, Instant oldestUnassignedSubmittedAt, List<Officer> officers) {}
}
