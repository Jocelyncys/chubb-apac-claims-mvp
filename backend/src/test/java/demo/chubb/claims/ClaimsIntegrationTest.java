package demo.chubb.claims;

import com.fasterxml.jackson.databind.ObjectMapper;
import demo.chubb.claims.claims.Claim.Market;
import demo.chubb.claims.exposure.ExposureProjection;
import demo.chubb.claims.messaging.ClaimEvent;
import demo.chubb.claims.messaging.ClaimMessaging;
import demo.chubb.claims.workflow.ClaimStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:integration;DB_CLOSE_DELAY=-1",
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
        mvc.perform(post(path + "/decision").header("X-Demo-Actor", "staff-apac")
                .contentType("application/json").content("""
                        {"outcome":"%s","reason":"Reviewed repair quote"}
                        """.formatted(outcome))).andExpect(status().is(expectedStatus));
    }
}
