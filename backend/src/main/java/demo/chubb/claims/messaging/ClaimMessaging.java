package demo.chubb.claims.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import demo.chubb.claims.exposure.ExposureProjection;
import demo.chubb.claims.workflow.ClaimStatus;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class ClaimMessaging {
    public static final String TOPIC = "claims.events.v1";
    private static final Logger log = LoggerFactory.getLogger(ClaimMessaging.class);

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ExposureProjection exposure;

    ClaimMessaging(JdbcTemplate db, ObjectMapper json, ExposureProjection exposure) {
        this.db = db;
        this.json = json;
        this.exposure = exposure;
    }

    public void enqueue(ClaimEvent event) {
        try {
            db.update("INSERT INTO claim_outbox (claim_id, payload) VALUES (?, ?)",
                    event.claimId(), json.writeValueAsString(event));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not encode claim event", ex);
        }
    }

    @Transactional
    public void project(ClaimEvent event) {
        boolean seen = Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM claim_events WHERE event_id = ?)", Boolean.class, event.eventId()));
        if (seen) {
            return;
        }
        List<UUID> existing = db.query("""
                SELECT event_id FROM claim_events WHERE claim_id = ? AND claim_version = ?
                """, (rs, row) -> rs.getObject(1, UUID.class), event.claimId(), event.claimVersion());
        if (!existing.isEmpty()) {
            log.warn("Ignoring event {} for claim {} version {} already recorded as {} correlationId={}",
                    event.eventId(), event.claimId(), event.claimVersion(), existing.getFirst(), event.correlationId());
            return;
        }
        db.update("""
                INSERT INTO claim_events (event_id, claim_id, claim_version, correlation_id,
                    event_type, status, actor_ref, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, event.eventId(), event.claimId(), event.claimVersion(), event.correlationId(), event.eventType(),
                event.status().name(), event.actorRef(), event.occurredAt().atOffset(ZoneOffset.UTC));
        exposure.apply(event);
    }

    public List<TimelineEntry> timeline(UUID claimId) {
        return db.query("""
                SELECT event_id, correlation_id, claim_version, event_type, status, actor_ref, occurred_at
                FROM claim_events WHERE claim_id = ? ORDER BY claim_version
                """, (rs, row) -> new TimelineEntry(rs.getObject("event_id", UUID.class),
                rs.getObject("correlation_id", UUID.class), rs.getLong("claim_version"), rs.getString("event_type"),
                ClaimStatus.valueOf(rs.getString("status")), rs.getString("actor_ref"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant()), claimId);
    }

    public record TimelineEntry(UUID eventId, UUID correlationId, long version, String eventType,
                                ClaimStatus status, String actorRef, Instant occurredAt) {}
}

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "claims.kafka.enabled", matchIfMissing = true)
class KafkaTransport {
    private static final Logger log = LoggerFactory.getLogger(KafkaTransport.class);

    private final JdbcTemplate db;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final ClaimMessaging messaging;

    KafkaTransport(JdbcTemplate db, KafkaTemplate<String, String> kafka, ObjectMapper json, ClaimMessaging messaging) {
        this.db = db;
        this.kafka = kafka;
        this.json = json;
        this.messaging = messaging;
    }

    @Bean
    NewTopic claimTopic() {
        return TopicBuilder.name(ClaimMessaging.TOPIC).partitions(1).replicas(1).build();
    }

    @Scheduled(fixedDelay = 750)
    void publish() {
        List<Pending> pending = db.query("""
                SELECT sequence_id, claim_id, payload FROM claim_outbox ORDER BY sequence_id LIMIT 50
                """, (rs, row) -> new Pending(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3)));
        for (Pending event : pending) {
            try {
                kafka.send(ClaimMessaging.TOPIC, event.claimId().toString(), event.payload()).get(8, TimeUnit.SECONDS);
                db.update("DELETE FROM claim_outbox WHERE sequence_id = ?", event.sequence());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException | RuntimeException ex) {
                log.warn("Outbox event {} will be retried: {}", event.sequence(), ex.getMessage());
                return;
            }
        }
    }

    @KafkaListener(topics = ClaimMessaging.TOPIC)
    void receive(ConsumerRecord<String, String> record) throws JsonProcessingException {
        ClaimEvent event = json.readValue(record.value(), ClaimEvent.class);
        messaging.project(event);
    }

    private record Pending(long sequence, UUID claimId, String payload) {}
}
