package com.transitandtile.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AdminAccess {
    public record Staff(long id) {}
    private final AccountService accounts;
    private final WebSession sessions;
    private final RequestThrottles throttles;

    AdminAccess(AccountService accounts,WebSession sessions,RequestThrottles throttles) {
        this.accounts=accounts;this.sessions=sessions;this.throttles=throttles;
    }

    public Staff require(HttpServletRequest request) {
        var actor=sessions.actor(request);
        if(actor==null) throw AccountService.signIn();
        if(!"PLATFORM_ADMIN".equals(accounts.get(actor).role()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"An active staff account is required.");
        return new Staff(actor.id());
    }

    public Staff requireRecentProof(HttpServletRequest request) {
        var staff=require(request);
        if(!sessions.hasRecentProof(request))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Confirm your staff password before this change.");
        return staff;
    }

    public void reconfirm(HttpServletRequest request,String password) {
        var staff=require(request);
        throttles.use("staff-proof:"+staff.id(),8,60);
        var self=accounts.get(sessions.actor(request));
        accounts.login(new AccountService.Login(self.email(),password));
        sessions.recordProof(request);
    }
}
