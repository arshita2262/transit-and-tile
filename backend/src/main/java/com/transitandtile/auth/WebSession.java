package com.transitandtile.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.stereotype.Component;

@Component
class WebSession {
    private record Grant(String reference, Instant accessUntil, Instant cancelUntil) implements Serializable {}
    private static final String START = "TRANSIT_AUTH_STARTED";
    private static final String PROOF = "TRANSIT_AUTH_RECENT";
    private static final String GUEST = "TRANSIT_GUEST_GRANT";
    private static final String NONCE = "TRANSIT_SESSION_NONCE";

    private final StaffSecondFactor staffFactor;
    private final Clock clock;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrf;

    WebSession(Clock clock, HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository csrf, StaffSecondFactor staffFactor) {
        this.staffFactor=staffFactor;
        this.clock = clock;
        this.contexts = contexts;
        this.csrf = csrf;
    }

    void signIn(AccountService.Self self, HttpServletRequest request, HttpServletResponse response) {
        if (self.role().equals("PLATFORM_ADMIN")) staffFactor.require(self.id(),request);
        clear(request, response);
        HttpSession session = request.getSession(true);
        session.setAttribute(START, clock.instant());
        session.setAttribute(PROOF, clock.instant());
        session.setMaxInactiveInterval(self.role().equals("PLATFORM_ADMIN") ? 900 : 1800);
        var actor = new AccountService.Actor(self.id(), self.role(), self.sessionEpoch());
        var authentication = UsernamePasswordAuthenticationToken.authenticated(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + actor.role())));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    boolean hasRecentProof(HttpServletRequest request) {
        var session=request.getSession(false);
        return session!=null && session.getAttribute(PROOF) instanceof Instant proof
                && clock.instant().isBefore(proof.plusSeconds(300));
    }

    void recordProof(HttpServletRequest request) {
        request.changeSessionId();
        request.getSession(false).setAttribute(PROOF,clock.instant());
    }

    void clear(HttpServletRequest request, HttpServletResponse response) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        csrf.saveToken(null, request, response);
    }

    AccountService.Actor actor(HttpServletRequest request) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AccountService.Actor actor)) return null;
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(START) instanceof Instant start)) return null;
        if (actor.role().equals("PLATFORM_ADMIN") && !staffFactor.accepts(actor.id(),request)) return null;
        long seconds = actor.role().equals("PLATFORM_ADMIN") ? 8 * 3600 : 12 * 3600;
        return clock.instant().isBefore(start.plusSeconds(seconds)) ? actor : null;
    }

    String nonce(HttpServletRequest request) {
        var session = request.getSession(true);
        String existing = (String) session.getAttribute(NONCE);
        if (existing != null) return existing;
        // Serialize only the one-time initialization within this app instance.
        synchronized (this) {
            existing = (String) session.getAttribute(NONCE);
            if (existing != null) return existing;
            existing = UUID.randomUUID().toString();
            session.setAttribute(NONCE, existing);
            return existing;
        }
    }

    void grantWithinOriginalWindow(HttpServletRequest request, String reference, Instant expires) {
        var session = request.getSession(true);
        var prior = current(request);
        if (prior != null && prior.reference().equals(reference)) return;
        session.setAttribute(GUEST, new Grant(reference, expires, null));
    }

    void grant(HttpServletRequest request, String reference, boolean cancel) {
        var session = request.getSession(true);
        session.setAttribute(GUEST, new Grant(reference, clock.instant().plusSeconds(30 * 60),
                cancel ? clock.instant().plusSeconds(5 * 60) : null));
    }

    String currentGuestReference(HttpServletRequest request) {
        var grant = current(request);
        return grant == null ? null : grant.reference();
    }

    boolean canCancel(HttpServletRequest request, String reference) {
        var grant = current(request);
        return grant != null && grant.reference().equals(reference) && grant.cancelUntil() != null
                && clock.instant().isBefore(grant.cancelUntil());
    }

    void clearCancel(HttpServletRequest request, String reference) {
        var grant = current(request);
        if (grant != null && grant.reference().equals(reference)) {
            request.getSession(false).setAttribute(GUEST, new Grant(reference, grant.accessUntil(), null));
        }
    }

    private Grant current(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(GUEST) instanceof Grant grant)) return null;
        return clock.instant().isBefore(grant.accessUntil()) ? grant : null;
    }
}
