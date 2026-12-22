package demo.chubb.claims.workflow;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static demo.chubb.claims.workflow.ClaimStatus.*;
import static demo.chubb.claims.workflow.ClaimStatus.Action.*;
import static org.assertj.core.api.Assertions.*;

class ClaimStatusTest {
    @Test
    void claimantCanRespondAndStaffCanSettleAfterReview() {
        assertThat(SUBMITTED.transition(REQUEST_INFO)).isEqualTo(INFO_REQUESTED);
        assertThat(INFO_REQUESTED.transition(PROVIDE_INFO)).isEqualTo(INFO_PROVIDED);
        assertThat(INFO_PROVIDED.transition(SETTLE)).isEqualTo(SETTLED);
        assertThat(SUBMITTED.transition(REJECT)).isEqualTo(REJECTED);
    }

    @Test
    void finalStatesRejectEveryAction() {
        for (ClaimStatus status : new ClaimStatus[] {REJECTED, SETTLED, WITHDRAWN}) {
            for (Action action : Action.values()) {
                assertThatThrownBy(() -> status.transition(action)).isInstanceOf(ResponseStatusException.class);
            }
        }
    }

    @Test
    void staffMustWaitForRequestedInformation() {
        assertThatThrownBy(() -> INFO_REQUESTED.transition(SETTLE)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> SUBMITTED.transition(PROVIDE_INFO)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void claimantCanWithdrawOnlyBeforeReviewStarts() {
        assertThat(SUBMITTED.transition(WITHDRAW)).isEqualTo(WITHDRAWN);
        assertThat(WITHDRAWN.isOpen()).isFalse();
        for (ClaimStatus status : new ClaimStatus[] {INFO_REQUESTED, INFO_PROVIDED}) {
            assertThatThrownBy(() -> status.transition(WITHDRAW)).isInstanceOf(ResponseStatusException.class);
        }
    }
}
