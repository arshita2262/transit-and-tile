package com.transitandtile.pricing;

import com.transitandtile.auth.AdminAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class PricingController {
    private final QuoteService quotes;
    private final PricingAdminService staff;
    private final AdminAccess access;
    private final com.transitandtile.auth.RequestThrottles throttles;
    PricingController(QuoteService quotes,PricingAdminService staff,AdminAccess access,com.transitandtile.auth.RequestThrottles throttles) {
        this.quotes=quotes;this.staff=staff;this.access=access;this.throttles=throttles;
    }

    @PostMapping("/quotes")
    ResponseEntity<QuoteService.Quote> quote(@Valid @RequestBody QuoteService.Cart cart,HttpServletRequest req) {
        throttles.use("quote:network:"+com.transitandtile.ops.RatePeer.of(req),60,60);
        return response(HttpStatus.OK,quotes.issue(cart));
    }

    @GetMapping("/admin/rooms/{id}/pricing")
    ResponseEntity<PricingAdminService.ListView> rules(@PathVariable long id,@RequestParam(required=false) Long before,HttpServletRequest req) {
        access.require(req);
        return response(HttpStatus.OK,staff.list(id,before));
    }

    @PostMapping("/admin/rooms/{id}/pricing")
    ResponseEntity<PricingAdminService.Saved> publish(@PathVariable long id,@Valid @RequestBody PricingAdminService.Form form,HttpServletRequest req) {
        return response(HttpStatus.CREATED,staff.publish(access.requireRecentProof(req).id(),id,form));
    }

    @PostMapping("/admin/rooms/{id}/pricing/{rule}/retire")
    ResponseEntity<PricingAdminService.Saved> retire(@PathVariable long id,@PathVariable long rule,
            @Valid @RequestBody PricingAdminService.Change form,HttpServletRequest req) {
        return response(HttpStatus.OK,staff.retire(access.requireRecentProof(req).id(),id,rule,form));
    }

    @PutMapping("/admin/hotels/{id}/pricing-weekend")
    ResponseEntity<PricingAdminService.Property> weekend(@PathVariable long id,
            @Valid @RequestBody PricingAdminService.Weekend form,HttpServletRequest req) {
        return response(HttpStatus.OK,staff.changeWeekend(access.requireRecentProof(req).id(),id,form));
    }

    private static <T> ResponseEntity<T> response(HttpStatus status,T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
