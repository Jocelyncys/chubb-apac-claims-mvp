package demo.chubb.claims.claims;

import demo.chubb.claims.exposure.ExposureProjection;
import demo.chubb.claims.messaging.ClaimMessaging;
import demo.chubb.claims.workflow.ClaimStatus;
import demo.chubb.claims.workload.WorkloadReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ClaimsController {
    private static final String ACTOR = "X-Demo-Actor";

    private final ClaimRepository claims;
    private final ClaimService service;
    private final ClaimMessaging messaging;
    private final ExposureProjection exposure;
    private final WorkloadReport workload;

    ClaimsController(ClaimRepository claims, ClaimService service, ClaimMessaging messaging, ExposureProjection exposure,
                     WorkloadReport workload) {
        this.claims = claims;
        this.service = service;
        this.messaging = messaging;
        this.exposure = exposure;
        this.workload = workload;
    }

    @GetMapping("/session")
    DemoIdentity session(@RequestHeader(name = ACTOR, required = false) String actor) {
        return DemoIdentity.from(actor);
    }

    @GetMapping("/claims")
    List<Claim> list(@RequestHeader(name = ACTOR, required = false) String actor) {
        return claims.list(DemoIdentity.from(actor));
    }

    @GetMapping("/claims/{id}")
    Detail detail(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor) {
        Claim claim = claims.get(id, DemoIdentity.from(actor), false);
        return new Detail(claim, messaging.timeline(id).stream().filter(event -> event.version() <= claim.version()).toList());
    }

    @PostMapping("/claims")
    @ResponseStatus(HttpStatus.CREATED)
    Claim submit(@RequestHeader(name = ACTOR, required = false) String actor,
                 @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                 @RequestAttribute(CorrelationFilter.ATTRIBUTE) UUID correlation,
                 @Valid @RequestBody Submission input) {
        return service.submit(DemoIdentity.from(actor), input.market(), input.line(),
                input.estimatedAmount(), input.description().strip(), correlation, idempotencyKey);
    }

    @PostMapping("/claims/{id}/assign")
    Claim assign(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor,
                 @RequestAttribute(CorrelationFilter.ATTRIBUTE) UUID correlation) {
        return service.assign(id, DemoIdentity.from(actor), correlation);
    }

    @PostMapping("/claims/{id}/info-request")
    Claim requestInfo(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor,
                      @RequestAttribute(CorrelationFilter.ATTRIBUTE) UUID correlation,
                      @Valid @RequestBody InfoRequest input) {
        return service.act(id, DemoIdentity.from(actor), ClaimStatus.Action.REQUEST_INFO,
                input.note().strip(), null, correlation);
    }

    @PostMapping(value = "/claims/{id}/info-response", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Claim provideInfo(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor,
                      @RequestAttribute(CorrelationFilter.ATTRIBUTE) UUID correlation,
                      @RequestParam(required = false) String note, @RequestParam(required = false) MultipartFile file)
            throws IOException {
        DemoIdentity caller = DemoIdentity.from(actor);
        caller.require(DemoIdentity.Role.CLAIMANT);
        String response = note == null ? "" : note.strip();
        ClaimRepository.Attachment attachment = file == null ? null : ClaimAttachments.read(file);
        if (response.length() > 1000 || (response.isEmpty() && attachment == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter up to 1,000 characters or attach a file");
        }
        return service.act(id, caller, ClaimStatus.Action.PROVIDE_INFO, response, attachment, correlation);
    }

    @GetMapping("/claims/{id}/attachment")
    ResponseEntity<byte[]> attachment(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor) {
        ClaimRepository.Attachment file = claims.attachment(id, DemoIdentity.from(actor));
        String name = ClaimAttachments.downloadName(file.name());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(file.content());
    }

    @PostMapping("/claims/{id}/decision")
    Claim decide(@PathVariable UUID id, @RequestHeader(name = ACTOR, required = false) String actor,
                 @RequestAttribute(CorrelationFilter.ATTRIBUTE) UUID correlation,
                 @Valid @RequestBody Decision input) {
        ClaimStatus.Action action = switch (input.outcome()) {
            case SETTLED -> ClaimStatus.Action.SETTLE;
            case REJECTED -> ClaimStatus.Action.REJECT;
        };
        return service.act(id, DemoIdentity.from(actor), action, input.reason().strip(), null, correlation);
    }

    @GetMapping("/exposure")
    List<ExposureProjection.Exposure> exposure(@RequestHeader(name = ACTOR, required = false) String actor) {
        DemoIdentity.from(actor).require(DemoIdentity.Role.STAFF);
        return exposure.summary();
    }

    @GetMapping("/workload")
    WorkloadReport.Workload workload(@RequestHeader(name = ACTOR, required = false) String actor) {
        DemoIdentity.from(actor).require(DemoIdentity.Role.STAFF);
        return workload.summary(DemoIdentity.STAFF);
    }

    public record Submission(@NotNull Claim.Market market, @NotNull Claim.Line line,
                             @NotNull @DecimalMin("0.01") @Digits(integer = 14, fraction = 2) BigDecimal estimatedAmount,
                             @NotBlank @Size(max = 1000) String description) {}

    public record InfoRequest(@NotBlank @Size(max = 1000) String note) {}

    public enum Outcome { SETTLED, REJECTED }

    public record Decision(@NotNull Outcome outcome, @NotBlank @Size(max = 1000) String reason) {}

    public record Detail(Claim claim, List<ClaimMessaging.TimelineEntry> timeline) {}
}
