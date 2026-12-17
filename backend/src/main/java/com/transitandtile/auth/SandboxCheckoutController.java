package com.transitandtile.auth;

import com.transitandtile.document.ConfirmationDocument;
import com.transitandtile.entity.Booking;
import com.transitandtile.payment.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class SandboxCheckoutController {
    record Simulation(@NotBlank @Size(max=36) String attempt,@NotNull CheckoutService.Fixture fixture) {}
    record StaffReason(@NotBlank @Size(max=300) String reason) {}
    private final CheckoutService payments;
    private final SandboxPaymentMode mode;
    private final WebSession sessions;
    private final AccountService accounts;
    private final AdminAccess staff;
    private final RequestThrottles throttles;
    private final ConfirmationDocument documents;

    SandboxCheckoutController(CheckoutService payments,SandboxPaymentMode mode,WebSession sessions,AccountService accounts,
                              AdminAccess staff,RequestThrottles throttles,ConfirmationDocument documents){
        this.payments=payments;this.mode=mode;this.sessions=sessions;this.accounts=accounts;this.staff=staff;
        this.throttles=throttles;this.documents=documents;
    }
    @GetMapping("/sandbox-payments/mode")
    ResponseEntity<Map<String,Boolean>> mode(){
        return privateResult(Map.of("enabled",mode.sandbox(),"newCheckout",mode.startNewHold()));
    }
    @GetMapping("/bookings/{ref}/sandbox-payment")
    ResponseEntity<CheckoutService.Checkout> status(@PathVariable String ref,HttpServletRequest req){
        return privateResult(payments.status(PhaseOneController.reference(ref),scope(req)));
    }
    @PostMapping("/bookings/{ref}/sandbox-payment/order")
    ResponseEntity<CheckoutService.Checkout> order(@PathVariable String ref,HttpServletRequest req){
        action(req);
        return privateResult(payments.start(PhaseOneController.reference(ref),scope(req)));
    }
    @PostMapping("/bookings/{ref}/sandbox-payment/verify")
    ResponseEntity<CheckoutService.Checkout> verify(@PathVariable String ref,HttpServletRequest req){
        action(req);
        return privateResult(payments.verifyLatest(PhaseOneController.reference(ref),scope(req)));
    }
    @PostMapping("/bookings/{ref}/sandbox-payment/release")
    ResponseEntity<CheckoutService.Checkout> release(@PathVariable String ref,HttpServletRequest req){
        action(req);
        return privateResult(payments.release(PhaseOneController.reference(ref),scope(req)));
    }
    @PostMapping("/bookings/{ref}/sandbox-payment/simulate")
    ResponseEntity<CheckoutService.Checkout> simulate(@PathVariable String ref,@Valid @RequestBody Simulation fixture,HttpServletRequest req){
        action(req);
        return privateResult(payments.simulate(PhaseOneController.reference(ref),fixture.attempt(),fixture.fixture(),scope(req)));
    }
    @GetMapping("/bookings/{ref}/sandbox-invoice")
    ResponseEntity<?> invoice(@PathVariable String ref,@RequestParam(defaultValue="false") boolean pdf,HttpServletRequest req){
        mode.require();action(req);
        var frozen=payments.invoice(PhaseOneController.reference(ref),scope(req));
        if(!pdf)return privateResult(frozen);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=sandbox-invoice.pdf").body(documents.renderSandboxInvoice(frozen));
    }
    @GetMapping("/admin/sandbox-payments")
    ResponseEntity<CheckoutService.StaffReport> staffReport(HttpServletRequest req){
        staff.require(req);return privateResult(payments.staffReport());
    }
    @PostMapping("/admin/sandbox-payments/reconcile")
    ResponseEntity<CheckoutService.StaffReport> reconcile(@Valid @RequestBody StaffReason reason,HttpServletRequest req){
        var actor=staff.requireRecentProof(req);action(req);return privateResult(payments.staffReconcile(actor.id(),reason.reason()));
    }
    private Consumer<Booking> scope(HttpServletRequest req){
        mode.require();
        var actor=sessions.actor(req);
        if(actor!=null&&!"CUSTOMER".equals(accounts.get(actor).role()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Use a customer or verified guest session.");
        var grant=sessions.currentGuestReference(req);
        return b->VerifiedBookingService.authorize(b,actor,grant);
    }
    private void action(HttpServletRequest req){
        mode.require();
        throttles.use("sandbox-checkout:network:"+com.transitandtile.ops.RatePeer.of(req),45,60);
    }
    private static <T> ResponseEntity<T> privateResult(T result){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(result);
    }
}
