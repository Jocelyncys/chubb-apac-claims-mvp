package demo.chubb.claims;

import com.fasterxml.jackson.databind.ObjectMapper;
import demo.chubb.claims.claims.Claim.Market;
import demo.chubb.claims.exposure.ExposureProjection;
import demo.chubb.claims.messaging.ClaimEvent;
import demo.chubb.claims.messaging.ClaimMessaging;
import demo.chubb.claims.workflow.ClaimStatus;
import jakarta.servlet.ServletException;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:integration;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000",
        "claims.seed.enabled=false"
})
@AutoConfigureMockMvc
@EmbeddedKafka(partitions = 1, topics = ClaimMessaging.TOPIC)
class ClaimsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ExposureProjection exposure;
    @Autowired ClaimMessaging messaging;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired JdbcTemplate db;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void runsHttpWorkflowThroughKafkaAndKeepsExposureIdempotent() throws Exception {
        UUID correlation = UUID.randomUUID();
        UUID claim = submit("SG", "100.10", correlation);
        UUID second = submit("SG", "0.20", UUID.randomUUID());
        UUID malaysia = submit("MY", "205.50", UUID.randomUUID());
        String path = "/api/claims/" + claim;

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("X-Demo-Actor", "alex-lim")).andExpect(status().isNotFound());
        mvc.perform(get("/api/exposure").header("X-Demo-Actor", "maya-tan")).andExpect(status().isForbidden());

        await().atMost(25, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(messaging.timeline(malaysia)).hasSize(1);
            assertThat(exposure.summary()).containsExactly(
                    new ExposureProjection.Exposure("MY", "MYR", 1, new BigDecimal("205.50")),
                    new ExposureProjection.Exposure("SG", "SGD", 2, new BigDecimal("100.30")));
        });
        var submitted = messaging.timeline(claim).getFirst();
        assertThat(submitted.correlationId()).isEqualTo(correlation);

        mvc.perform(post(path + "/info-request").header("X-Demo-Actor", "staff-apac")
                .contentType("application/json").content("""
                        {"note":"Upload the repair quote"}
                        """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INFO_REQUESTED"));
        decision(path, "SETTLED", 409);
        mvc.perform(multipart(path + "/info-response").file(new MockMultipartFile(
                        "file", "quote.txt", "text/plain", new byte[]{65}))
                .param("note", "Quote attached").header("X-Demo-Actor", "maya-tan"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INFO_PROVIDED"));
        mvc.perform(get(path + "/attachment").header("X-Demo-Actor", "staff-apac"))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{65}));

        decision(path, "REJECTED", 200);
        decision(path, "SETTLED", 409);
        await().atMost(25, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(messaging.timeline(claim)).extracting(ClaimMessaging.TimelineEntry::status)
                    .containsExactly(ClaimStatus.SUBMITTED, ClaimStatus.INFO_REQUESTED,
                            ClaimStatus.INFO_PROVIDED, ClaimStatus.REJECTED);
            assertThat(exposure.summary()).containsExactly(
                    new ExposureProjection.Exposure("MY", "MYR", 1, new BigDecimal("205.50")),
                    new ExposureProjection.Exposure("SG", "SGD", 1, new BigDecimal("0.20")));
        });

        ClaimEvent duplicate = new ClaimEvent(submitted.eventId(), correlation, claim, 1, ClaimEvent.SUBMITTED,
                ClaimStatus.SUBMITTED, Market.SG, "SGD", new BigDecimal("100.10"), "maya-tan", submitted.occurredAt());
        kafka.send(ClaimMessaging.TOPIC, claim.toString(), json.writeValueAsString(duplicate)).get(10, TimeUnit.SECONDS);
        decision("/api/claims/" + second, "SETTLED", 200);
        await().atMost(25, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(messaging.timeline(second)).hasSize(2);
            assertThat(messaging.timeline(claim)).hasSize(4);
            assertThat(exposure.summary()).containsExactly(
                    new ExposureProjection.Exposure("MY", "MYR", 1, new BigDecimal("205.50")));
        });
    }

    @Test
    void olderSnapshotCannotReopenDecidedClaim() {
        UUID id = UUID.randomUUID();
        messaging.project(event(id, 2, ClaimStatus.SETTLED, ClaimEvent.DECIDED));
        messaging.project(event(id, 1, ClaimStatus.SUBMITTED, ClaimEvent.SUBMITTED));
        assertThat(messaging.timeline(id)).extracting(ClaimMessaging.TimelineEntry::version).containsExactly(1L, 2L);
        assertThat(exposure.summary()).noneMatch(row -> row.currency().equals("THB"));
    }

    @Test
    void concurrentCreationRetriesShareOneClaimAndEvent() throws Exception {
        String key = UUID.randomUUID().toString();
        String submission = """
                {"market":"AU","line":"MOTOR","estimatedAmount":42,"description":"Hail damage"}
                """;
        UUID claim;
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<UUID> create = () -> {
                start.await(10, TimeUnit.SECONDS);
                var response = postSubmission(key, submission).andExpect(status().isCreated()).andReturn();
                return UUID.fromString(json.readTree(response.getResponse().getContentAsString()).get("id").asText());
            };
            var first = workers.submit(create);
            var retry = workers.submit(create);
            claim = first.get(15, TimeUnit.SECONDS);
            assertThat(retry.get(15, TimeUnit.SECONDS)).isEqualTo(claim);
        }
        postSubmission(key, submission.replace("42", "43")).andExpect(status().isConflict());
        postSubmission("invalid key", submission).andExpect(status().isBadRequest());
        decision("/api/claims/" + claim, "SETTLED", 200);
        postSubmission(key, submission.replace("42", "42.00")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(claim.toString()))
                .andExpect(jsonPath("$.status").value("SETTLED"));
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            assertThat(messaging.timeline(claim)).extracting(ClaimMessaging.TimelineEntry::eventType)
                    .containsExactly(ClaimEvent.SUBMITTED, ClaimEvent.DECIDED);
            assertThat(pendingEvents(claim)).isZero();
        });
        assertThat(publishedEvents(claim)).extracting(ClaimEvent::eventType)
                .containsExactly(ClaimEvent.SUBMITTED, ClaimEvent.DECIDED);
    }

    @Test
    void conflictingEventForTheSameVersionKeepsTheFirstSnapshot() {
        UUID claim = UUID.randomUUID();
        messaging.project(event(claim, 2, ClaimStatus.SETTLED, ClaimEvent.DECIDED));
        messaging.project(event(claim, 2, ClaimStatus.SUBMITTED, ClaimEvent.SUBMITTED));
        assertThat(messaging.timeline(claim)).extracting(ClaimMessaging.TimelineEntry::status)
                .containsExactly(ClaimStatus.SETTLED);
        assertThat(exposure.summary()).noneMatch(row -> row.currency().equals("THB"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void validatesAttachmentsAndEchoesCorrelationOnSuccessAndErrors(CapturedOutput logs) throws Exception {
        UUID claim = submit("AU", "42", UUID.randomUUID());
        String path = "/api/claims/" + claim;
        mvc.perform(post(path + "/info-request").header("X-Demo-Actor", "staff-apac")
                .contentType("application/json").content("{\"note\":\"Upload the quote\"}"))
                .andExpect(status().isOk());

        UUID correlation = UUID.randomUUID();
        upload(path, correlation, "../quote.txt", "text/plain", new byte[]{65})
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-Correlation-Id", correlation.toString()));
        upload(path, correlation, "quote.exe", "text/plain", new byte[]{65})
                .andExpect(status().isUnsupportedMediaType());
        upload(path, correlation, "quote.txt", "application/pdf", new byte[]{65})
                .andExpect(status().isUnsupportedMediaType());
        upload(path, correlation, "quote.pdf", "application/pdf", new byte[]{65})
                .andExpect(status().isUnsupportedMediaType());
        upload(path, correlation, "quote.txt", "text/plain", new byte[]{0})
                .andExpect(status().isUnsupportedMediaType());
        upload(path, correlation, "quote.txt", "text/plain", new byte[2 * 1024 * 1024 + 1])
                .andExpect(status().isPayloadTooLarge());

        byte[] pdf = "%PDF-1.7\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        upload(path, correlation, "repair quote.PDF", "application/pdf", pdf)
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", correlation.toString()));
        mvc.perform(get(path + "/attachment").header("X-Demo-Actor", "alex-lim"))
                .andExpect(status().isNotFound())
                .andExpect(header().exists("X-Correlation-Id"));
        mvc.perform(get(path + "/attachment").header("X-Demo-Actor", "staff-apac")
                        .header("X-Correlation-Id", correlation))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"repair quote.PDF\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Correlation-Id", correlation.toString()))
                .andExpect(content().contentType("application/octet-stream"))
                .andExpect(content().bytes(pdf));
        mvc.perform(get(path).header("X-Demo-Actor", "staff-apac").header("X-Correlation-Id", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists("X-Correlation-Id"));
        assertThat(logs.getOut()).contains("correlationId=" + correlation);
        decision(path, "SETTLED", 200);
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var timeline = messaging.timeline(claim);
            assertThat(timeline).hasSize(4);
            assertThat(timeline.get(2).correlationId()).isEqualTo(correlation);
        });
    }

    private ResultActions upload(String path, UUID correlation, String name, String mediaType, byte[] content)
            throws Exception {
        return mvc.perform(multipart(path + "/info-response")
                .file(new MockMultipartFile("file", name, mediaType, content))
                .header("X-Demo-Actor", "maya-tan").header("X-Correlation-Id", correlation));
    }

    private ResultActions postSubmission(String key, String body) throws Exception {
        return mvc.perform(post("/api/claims").header("X-Demo-Actor", "maya-tan")
                .header("Idempotency-Key", key).contentType("application/json").content(body));
    }

    @Test
    void concurrentSettlementAndRejectionEmitOneDecision() throws Exception {
        UUID claim = submit("AU", "100.00", UUID.randomUUID());
        String path = "/api/claims/" + claim;
        String winner;
        try (var workers = Executors.newFixedThreadPool(2)) {
            var responses = new TransactionTemplate(transactions).execute(transaction -> {
                db.queryForObject("SELECT id FROM claims WHERE id = ? FOR UPDATE", UUID.class, claim);
                var settle = workers.submit(() -> performDecision(path, "SETTLED").andReturn());
                var reject = workers.submit(() -> performDecision(path, "REJECTED").andReturn());

                // Release the row only after both HTTP transactions are waiting for it.
                await().pollInSameThread().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                        assertThat(db.queryForObject("""
                                SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID = SESSION_ID()
                                """, Integer.class)).isEqualTo(2));
                return List.of(settle, reject);
            });
            int settleStatus = responses.getFirst().get(15, TimeUnit.SECONDS).getResponse().getStatus();
            int rejectStatus = responses.getLast().get(15, TimeUnit.SECONDS).getResponse().getStatus();
            assertThat(List.of(settleStatus, rejectStatus)).containsExactlyInAnyOrder(200, 409);
            winner = settleStatus == 200 ? "SETTLED" : "REJECTED";
        }

        mvc.perform(get(path).header("X-Demo-Actor", "staff-apac"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.status").value(winner))
                .andExpect(jsonPath("$.claim.version").value(2));
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            assertThat(messaging.timeline(claim)).hasSize(2);
            assertThat(pendingEvents(claim)).isZero();
        });
        assertThat(publishedEvents(claim).stream().filter(event -> ClaimEvent.DECIDED.equals(event.eventType())).toList())
                .singleElement().satisfies(event -> {
            assertThat(event.status().name()).isEqualTo(winner);
            assertThat(event.claimVersion()).isEqualTo(2);
        });
    }

    @Test
    void outboxInsertFailureRollsBackDecision() throws Exception {
        UUID claim = submit("AU", "100.00", UUID.randomUUID());
        String path = "/api/claims/" + claim;
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            assertThat(messaging.timeline(claim)).hasSize(1);
            assertThat(pendingEvents(claim)).isZero();
        });
        String claimQuery = """
                SELECT status, version, assignee_ref, decision_reason, updated_at FROM claims WHERE id = ?
                """;
        var submitted = db.queryForMap(claimQuery, claim);

        db.execute("""
                ALTER TABLE claim_outbox ADD CONSTRAINT deny_decision_outbox
                CHECK (claim_id <> CAST('%s' AS UUID))
                """.formatted(claim));
        try {
            assertThatThrownBy(() -> performDecision(path, "SETTLED"))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(DataIntegrityViolationException.class)
                    .rootCause().hasMessageContaining("DENY_DECISION_OUTBOX");
            assertThat(db.queryForMap(claimQuery, claim)).isEqualTo(submitted);
            assertThat(pendingEvents(claim)).isZero();
            assertThat(messaging.timeline(claim)).extracting(ClaimMessaging.TimelineEntry::eventType)
                    .containsExactly(ClaimEvent.SUBMITTED);
        } finally {
            db.execute("ALTER TABLE claim_outbox DROP CONSTRAINT deny_decision_outbox");
        }

        decision(path, "SETTLED", 200);
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() ->
                assertThat(messaging.timeline(claim)).extracting(ClaimMessaging.TimelineEntry::status)
                        .containsExactly(ClaimStatus.SUBMITTED, ClaimStatus.SETTLED));
    }

    @Test
    void pickUpGuardsOwnershipAndFeedsTeamWorkload() throws Exception {
        UUID decidedClaim = submit("HK", "300.00", UUID.randomUUID());
        UUID openClaim = submit("HK", "50.00", UUID.randomUUID());
        String path = "/api/claims/" + decidedClaim;

        assign(path, "maya-tan").andExpect(status().isForbidden());
        assign(path, "staff-sg").andExpect(status().isOk())
                .andExpect(jsonPath("$.assigneeRef").value("staff-sg"))
                .andExpect(jsonPath("$.version").value(2));
        assign(path, "staff-sg").andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        assign(path, "staff-apac").andExpect(status().isConflict());
        decision(path, "SETTLED", 409); // staff-apac cannot decide staff-sg's claim
        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-sg").contentType("application/json")
                        .content("{\"outcome\":\"SETTLED\",\"reason\":\"Quote approved\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        assign(path, "staff-sg").andExpect(status().isConflict());
        assign("/api/claims/" + openClaim, "staff-sg").andExpect(status().isOk());

        mvc.perform(get("/api/workload").header("X-Demo-Actor", "maya-tan")).andExpect(status().isForbidden());
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            assertThat(messaging.timeline(decidedClaim)).extracting(ClaimMessaging.TimelineEntry::eventType)
                    .containsExactly(ClaimEvent.SUBMITTED, ClaimEvent.ASSIGNED, ClaimEvent.DECIDED);
            var body = mvc.perform(get("/api/workload").header("X-Demo-Actor", "staff-apac"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var officer = json.readTree(body).get("officers").get(1);
            assertThat(officer.get("ref").asText()).isEqualTo("staff-sg");
            assertThat(officer.get("open").asLong()).isEqualTo(1);
            assertThat(officer.get("oldestOpenSubmittedAt").isTextual()).isTrue();
            assertThat(officer.get("decided").asLong()).isEqualTo(1);
            assertThat(officer.get("settled").asLong()).isEqualTo(1);
            assertThat(officer.get("avgHoursToDecision").isNumber()).isTrue();
        });

        // Other tests assert exact exposure across the shared database, so leave nothing open.
        mvc.perform(post("/api/claims/" + openClaim + "/decision").header("X-Demo-Actor", "staff-sg")
                        .contentType("application/json").content("{\"outcome\":\"REJECTED\",\"reason\":\"Test cleanup\"}"))
                .andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() ->
                assertThat(exposure.summary()).noneMatch(row -> row.currency().equals("HKD")));
    }

    @Test
    void claimantCanAmendOrWithdrawOnlyBeforePickUp() throws Exception {
        UUID amended = submit("PH", "100.00", UUID.randomUUID());
        UUID withdrawn = submit("PH", "40.00", UUID.randomUUID());
        String path = "/api/claims/" + amended;
        String valid = "{\"line\":\"PROPERTY\",\"estimatedAmount\":250.50,\"description\":\"Hail damage to roof\"";

        // Only line, amount and description bind. Status, market and assignee in the body are ignored.
        amend(path, "maya-tan", valid + ",\"status\":\"SETTLED\",\"market\":\"SG\",\"assigneeRef\":\"maya-tan\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line").value("PROPERTY"))
                .andExpect(jsonPath("$.estimatedAmount").value(250.50))
                .andExpect(jsonPath("$.description").value("Hail damage to roof"))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.market").value("PH"))
                .andExpect(jsonPath("$.assigneeRef").isEmpty())
                .andExpect(jsonPath("$.version").value(2));

        for (String invalid : List.of(
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":250.50,\"description\":\"Roof\\u0000\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":250.50,\"description\":\"Roof \\u001b[2J\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":250.50,\"description\":\"   \"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":250.50,\"description\":\"" + "x".repeat(1001) + "\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":0,\"description\":\"Roof\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":-5,\"description\":\"Roof\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":1.234,\"description\":\"Roof\"}",
                "{\"line\":\"PROPERTY\",\"estimatedAmount\":\"abc\",\"description\":\"Roof\"}",
                "{\"line\":\"BOAT\",\"estimatedAmount\":10,\"description\":\"Roof\"}",
                "{\"estimatedAmount\":10,\"description\":\"Roof\"}",
                "not json")) {
            amend(path, "maya-tan", invalid).andExpect(status().isBadRequest());
        }
        amend("/api/claims/not-a-uuid", "maya-tan", valid + "}").andExpect(status().isBadRequest());
        amend(path, "someone-else", valid + "}").andExpect(status().isUnauthorized());
        amend(path, "staff-apac", valid + "}").andExpect(status().isForbidden());
        amend(path, "alex-lim", valid + "}").andExpect(status().isNotFound()); // another claimant's claim stays hidden
        withdraw(path, "staff-apac").andExpect(status().isForbidden());
        withdraw(path, "alex-lim").andExpect(status().isNotFound());

        assign(path, "staff-apac").andExpect(status().isOk());
        amend(path, "maya-tan", valid + "}").andExpect(status().isConflict());
        withdraw(path, "maya-tan").andExpect(status().isConflict());

        String other = "/api/claims/" + withdrawn;
        withdraw(other, "maya-tan").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHDRAWN")).andExpect(jsonPath("$.version").value(2));
        withdraw(other, "maya-tan").andExpect(status().isConflict());
        amend(other, "maya-tan", valid + "}").andExpect(status().isConflict());
        assign(other, "staff-apac").andExpect(status().isConflict());

        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            assertThat(messaging.timeline(amended)).extracting(ClaimMessaging.TimelineEntry::eventType)
                    .containsExactly(ClaimEvent.SUBMITTED, ClaimEvent.AMENDED, ClaimEvent.ASSIGNED);
            assertThat(messaging.timeline(withdrawn)).extracting(ClaimMessaging.TimelineEntry::eventType)
                    .containsExactly(ClaimEvent.SUBMITTED, ClaimEvent.WITHDRAWN);
            // The amended estimate replaces the original, and the withdrawn claim no longer counts.
            assertThat(exposure.summary()).filteredOn(row -> row.currency().equals("PHP"))
                    .containsExactly(new ExposureProjection.Exposure("PH", "PHP", 1, new BigDecimal("250.50")));
        });

        // Other tests assert exact exposure across the shared database, so leave nothing open.
        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"outcome\":\"REJECTED\",\"reason\":\"Test cleanup\"}")).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() ->
                assertThat(exposure.summary()).noneMatch(row -> row.currency().equals("PHP")));
    }

    @Test
    void freeTextRejectsControlCharactersOnEveryEndpoint() throws Exception {
        mvc.perform(post("/api/claims").header("X-Demo-Actor", "maya-tan").contentType("application/json")
                        .content("{\"market\":\"PH\",\"line\":\"MOTOR\",\"estimatedAmount\":5,\"description\":\"a\\u0007b\"}"))
                .andExpect(status().isBadRequest());
        UUID claim = submit("PH", "5.00", UUID.randomUUID());
        String path = "/api/claims/" + claim;
        mvc.perform(post(path + "/info-request").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"note\":\"Send \\u0000 photos\"}")).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"outcome\":\"SETTLED\",\"reason\":\"ok\\u001b\"}")).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/info-request").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"note\":\"Send\\nphotos\\tplease\"}")).andExpect(status().isOk()); // line breaks and tabs are fine
        mvc.perform(multipart(path + "/info-response").param("note", "here\0").header("X-Demo-Actor", "maya-tan"))
                .andExpect(status().isBadRequest());

        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"outcome\":\"REJECTED\",\"reason\":\"Test cleanup\"}")).andExpect(status().isConflict());
        mvc.perform(multipart(path + "/info-response").param("note", "photos attached").header("X-Demo-Actor", "maya-tan"))
                .andExpect(status().isOk());
        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac").contentType("application/json")
                .content("{\"outcome\":\"REJECTED\",\"reason\":\"Test cleanup\"}")).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() ->
                assertThat(exposure.summary()).noneMatch(row -> row.currency().equals("PHP")));
    }

    private ResultActions amend(String path, String actor, String body) throws Exception {
        return mvc.perform(put(path).header("X-Demo-Actor", actor).contentType("application/json").content(body));
    }

    private ResultActions withdraw(String path, String actor) throws Exception {
        return mvc.perform(post(path + "/withdraw").header("X-Demo-Actor", actor));
    }

    private ResultActions assign(String path, String actor) throws Exception {
        return mvc.perform(post(path + "/assign").header("X-Demo-Actor", actor));
    }

    private int pendingEvents(UUID claim) {
        return db.queryForObject("SELECT COUNT(*) FROM claim_outbox WHERE claim_id = ?", Integer.class, claim);
    }

    private List<ClaimEvent> publishedEvents(UUID claim) throws Exception {
        var properties = KafkaTestUtils.consumerProps("decision-test-" + claim, "false", broker);
        try (var consumer = new KafkaConsumer<>(properties, new StringDeserializer(), new StringDeserializer())) {
            var partition = new TopicPartition(ClaimMessaging.TOPIC, 0);
            var partitions = List.of(partition);
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            int records = Math.toIntExact(consumer.endOffsets(partitions).get(partition) - consumer.position(partition));
            List<ClaimEvent> events = new ArrayList<>();
            for (var record : KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(10), records)) {
                if (record.key().equals(claim.toString())) {
                    events.add(json.readValue(record.value(), ClaimEvent.class));
                }
            }
            return events;
        }
    }

    private ClaimEvent event(UUID id, long version, ClaimStatus status, String type) {
        return new ClaimEvent(UUID.randomUUID(), UUID.randomUUID(), id, version, type, status, Market.TH, "THB",
                BigDecimal.TEN, "staff-apac", Instant.now());
    }

    private UUID submit(String market, String amount, UUID correlation) throws Exception {
        var result = mvc.perform(post("/api/claims").header("X-Demo-Actor", "maya-tan")
                .header("X-Correlation-Id", correlation).contentType("application/json").content("""
                        {"market":"%s","line":"MOTOR","estimatedAmount":%s,"description":"Bumper damage"}
                        """.formatted(market, amount))).andExpect(status().isCreated()).andReturn();
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString()).get("id").asText());
    }

    private void decision(String path, String outcome, int expectedStatus) throws Exception {
        performDecision(path, outcome).andExpect(status().is(expectedStatus));
    }

    private ResultActions performDecision(String path, String outcome) throws Exception {
        return mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac")
                .contentType("application/json").content("""
                        {"outcome":"%s","reason":"Reviewed repair quote"}
                        """.formatted(outcome)));
    }
}
