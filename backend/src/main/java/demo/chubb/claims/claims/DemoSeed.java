package demo.chubb.claims.claims;

import demo.chubb.claims.workflow.ClaimStatus.Action;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

import static demo.chubb.claims.claims.Claim.Line.*;
import static demo.chubb.claims.claims.Claim.Market.*;

@Component
@ConditionalOnProperty(name = "claims.seed.enabled", matchIfMissing = true)
class DemoSeed implements ApplicationRunner {
    private final ClaimRepository claims;
    private final ClaimService service;

    DemoSeed(ClaimRepository claims, ClaimService service) {
        this.claims = claims;
        this.service = service;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (!claims.isEmpty()) {
            return;
        }
        DemoIdentity maya = DemoIdentity.from("maya-tan");
        DemoIdentity alex = DemoIdentity.from("alex-lim");
        DemoIdentity staff = DemoIdentity.from("staff-apac");
        DemoIdentity singapore = DemoIdentity.from("staff-sg");

        Claim hail = seed(alex, AU, MOTOR, "4600", "Hail dents to bonnet and roof in Brisbane.");
        service.act(hail.id(), staff, Action.SETTLE, "Approved based on the panel repair estimate.", null, UUID.randomUUID());

        Claim leak = seed(alex, SG, PROPERTY, "2100", "Water damage to flooring in a rental flat in Queenstown.");
        service.act(leak.id(), singapore, Action.REJECT, "The reported date predates the demo policy start.", null, UUID.randomUUID());

        seed(alex, AU, PROPERTY, "8350", "Storm damaged gutters and caused ceiling water ingress in Perth.");
        seed(alex, PH, PROPERTY, "94500", "Typhoon winds damaged the roof of a townhouse in Quezon City.");
        seed(maya, TH, MOTOR, "58700", "Rear bumper and parking sensor damage after a collision in Bangkok.");
        seed(maya, HK, PROPERTY, "18200", "Burst pipe damaged fixtures and cabinets in Kowloon.");
        Claim wing = seed(maya, MY, MOTOR, "7200", "Front wing and headlamp damage after a collision in Petaling Jaya.");
        service.assign(wing.id(), singapore, UUID.randomUUID());

        Claim kitchen = seed(maya, SG, PROPERTY, "12450", "A burst kitchen pipe damaged cabinetry in a Tampines flat.");
        service.act(kitchen.id(), staff, Action.REQUEST_INFO, "Please share the plumber's report or invoice.", null, UUID.randomUUID());
    }

    private Claim seed(DemoIdentity owner, Claim.Market market, Claim.Line line, String amount, String description) {
        return service.submit(owner, market, line, new BigDecimal(amount), description, UUID.randomUUID(), null);
    }
}
