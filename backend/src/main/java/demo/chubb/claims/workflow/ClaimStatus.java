package demo.chubb.claims.workflow;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public enum ClaimStatus {
    SUBMITTED, INFO_REQUESTED, INFO_PROVIDED, SETTLED, REJECTED;

    public enum Action {
        REQUEST_INFO, PROVIDE_INFO, SETTLE, REJECT
    }

    public ClaimStatus transition(Action action) {
        return switch (action) {
            case REQUEST_INFO -> requireReviewable(INFO_REQUESTED);
            case PROVIDE_INFO -> {
                if (this != INFO_REQUESTED) {
                    throw conflict();
                }
                yield INFO_PROVIDED;
            }
            case SETTLE -> requireReviewable(SETTLED);
            case REJECT -> requireReviewable(REJECTED);
        };
    }

    public boolean isOpen() {
        return this != SETTLED && this != REJECTED;
    }

    private ClaimStatus requireReviewable(ClaimStatus next) {
        if (this == SUBMITTED || this == INFO_PROVIDED) {
            return next;
        }
        throw conflict();
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Action is unavailable while claim is " + name());
    }
}
