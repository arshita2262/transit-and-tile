package com.transitandtile.auth;

import com.transitandtile.notification.BookingInbox;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/me/notifications")
class InboxController {
    private final BookingInbox inbox;
    private final WebSession sessions;
    private final AccountService accounts;
    InboxController(BookingInbox inbox,WebSession sessions,AccountService accounts){
        this.inbox=inbox;this.sessions=sessions;this.accounts=accounts;
    }

    @GetMapping
    ResponseEntity<BookingInbox.Page> list(@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="16") int size,HttpServletRequest request){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inbox.list(customer(request),page,size));
    }

    @PostMapping("/{id}/read")
    ResponseEntity<Void> read(@PathVariable long id,HttpServletRequest request){
        inbox.read(customer(request),id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private long customer(HttpServletRequest request){
        var actor=sessions.actor(request);
        if(actor==null)throw AccountService.signIn();
        var self=accounts.get(actor);
        if(!"CUSTOMER".equals(self.role()))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Use a customer account.");
        return self.id();
    }
}
