package demo.chubb.claims.claims;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record DemoIdentity(String ref, Role role) {
    public enum Role { CLAIMANT, STAFF }

    public static DemoIdentity from(String ref) {
        if ("staff-apac".equals(ref)) {
            return new DemoIdentity(ref, Role.STAFF);
        }
        if ("maya-tan".equals(ref) || "alex-lim".equals(ref)) {
            return new DemoIdentity(ref, Role.CLAIMANT);
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Choose a demo identity");
    }

    public void require(Role expected) {
        if (role != expected) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This action requires " + expected);
        }
    }
}
