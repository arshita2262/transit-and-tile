package com.transitandtile.auth;

import com.transitandtile.dto.request.BookingRequest;
import com.transitandtile.dto.response.BookingResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Locale;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class PhaseOneController {
    record Session(AccountService.Self actor, String csrfToken, String guestReference) {}
    record GuestAccess(BookingResponse booking, boolean cancelVerified) {}
    record CancelInput(@jakarta.validation.constraints.PositiveOrZero Integer version, java.math.BigDecimal acceptedFee) {}
    private final AccountService accounts;
    private final WebSession session;
    private final RequestThrottles throttle;
    private final VerifiedBookingService bookings;
    private final GuestChallengeService challenges;
    private final com.transitandtile.document.ConfirmationDocument documents;

    PhaseOneController(AccountService accounts, WebSession session, RequestThrottles throttle,
                       VerifiedBookingService bookings, GuestChallengeService challenges, com.transitandtile.document.ConfirmationDocument documents) {
        this.accounts = accounts;
        this.session = session;
        this.throttle = throttle;
        this.bookings = bookings;
        this.challenges = challenges;
        this.documents = documents;
    }

    @GetMapping("/session")
    ResponseEntity<Session> bootstrap(CsrfToken csrf, HttpServletRequest request) {
        var actor = session.actor(request);
        AccountService.Self customer = null;
        if (actor != null) {
            try { customer = accounts.get(actor); }
            catch (ResponseStatusException unavailable) {
                if (unavailable.getStatusCode() != HttpStatus.UNAUTHORIZED) throw unavailable;
            }
        }
        session.nonce(request);
        return privateResponse(HttpStatus.OK, new Session(customer, csrf.getToken(), session.currentGuestReference(request)));
    }

    @PostMapping("/auth/register")
    ResponseEntity<AccountService.Self> register(@Valid @RequestBody AccountService.Register data,
            HttpServletRequest request) {
        throttle.use("register:network:" + com.transitandtile.ops.RatePeer.of(request), 15, 3600);
        return privateResponse(HttpStatus.CREATED, accounts.register(data));
    }

    @PostMapping("/auth/login")
    ResponseEntity<AccountService.Self> login(@Valid @RequestBody AccountService.Login data,
            HttpServletRequest request, HttpServletResponse response) {
        throttle.use("login:network:" + com.transitandtile.ops.RatePeer.of(request), 40, 60);
        throttle.use("login:subject:" + GuestCodeCrypto.hash(AccountService.normalize(data.email())), 8, 60);
        var account = accounts.login(data);
        session.signIn(account, request, response);
        return privateResponse(HttpStatus.OK, account);
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        session.clear(request, response);
        return privateResponse(HttpStatus.NO_CONTENT, null);
    }

    @GetMapping("/me")
    ResponseEntity<AccountService.Self> profile(HttpServletRequest request) {
        return privateResponse(HttpStatus.OK, accounts.get(customer(request)));
    }

    @PatchMapping("/me")
    ResponseEntity<AccountService.Self> edit(@Valid @RequestBody AccountService.Edit data, HttpServletRequest request) {
        return privateResponse(HttpStatus.OK, accounts.edit(customer(request), data));
    }

    @GetMapping("/me/bookings")
    ResponseEntity<VerifiedBookingService.History> history(@RequestParam(defaultValue="all") String bucket,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size, HttpServletRequest request) {
        return privateResponse(HttpStatus.OK, bookings.history(customer(request), bucket, page, size));
    }

    @PostMapping("/bookings")
    ResponseEntity<BookingResponse> reserve(@Valid @RequestBody BookingRequest data,
            @RequestHeader(name="Idempotency-Key", required=false) String key, HttpServletRequest request) {
        throttle.use("reserve:" + com.transitandtile.ops.RatePeer.of(request), 60, 60);
        var actor = session.actor(request);
        if (actor != null) actor = customer(request);
        else if (org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()
                .getPrincipal() instanceof AccountService.Actor) throw AccountService.signIn();
        var result = bookings.create(data, actor, session.nonce(request), key);
        if (actor == null) session.grantWithinOriginalWindow(request, result.booking().getBookingReference(), result.guestGrantUntil());
        return privateResponse(result.created() ? HttpStatus.CREATED : HttpStatus.OK, result.booking());
    }

    @GetMapping("/bookings/{reference}")
    ResponseEntity<BookingResponse> booking(@PathVariable String reference, HttpServletRequest request) {
        return privateResponse(HttpStatus.OK, bookings.read(reference(reference), authorizedActor(request),
                session.currentGuestReference(request)));
    }

    @GetMapping("/bookings/{reference}/confirmation-document")
    ResponseEntity<byte[]> confirmation(@PathVariable String reference,HttpServletRequest request){
        throttle.use("document:network:"+com.transitandtile.ops.RatePeer.of(request),18,60);
        var stay=bookings.read(reference(reference),authorizedActor(request),session.currentGuestReference(request));
        if(java.util.Set.of("PENDING","EXPIRED").contains(stay.getStatus()))throw new ResponseStatusException(
                HttpStatus.CONFLICT,"A confirmation document is available only after the stay is confirmed.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=stay-confirmation.pdf")
                .contentType(MediaType.APPLICATION_PDF).body(documents.render(stay));
    }

    @PostMapping("/bookings/{reference}/cancel")
    ResponseEntity<BookingResponse> cancel(@PathVariable String reference,
            @RequestHeader(name="Idempotency-Key", required=false) String changeKey,
            @Valid @RequestBody(required=false) CancelInput input, HttpServletRequest request) {
        String bookingRef = reference(reference);
        var response = bookings.cancel(bookingRef, authorizedActor(request), session.currentGuestReference(request),
                session.canCancel(request, bookingRef), session.nonce(request), changeKey,
                input == null ? null : input.version(), input == null ? null : input.acceptedFee());
        session.clearCancel(request, bookingRef);
        return privateResponse(HttpStatus.OK, response);
    }

    @PostMapping("/guest/challenges")
    ResponseEntity<GuestChallengeService.Challenge> challenge(@Valid @RequestBody GuestChallengeService.Request input,
            HttpServletRequest request) {
        throttle.use("proof:network:" + com.transitandtile.ops.RatePeer.of(request), 20, 60);
        throttle.use("proof:recipient:" + GuestCodeCrypto.hash(AccountService.normalize(input.email())), 8, 3600);
        // The response deliberately does not say whether the reservation exists.
        return privateResponse(HttpStatus.ACCEPTED, challenges.issue(input, session.nonce(request)));
    }

    @PostMapping("/guest/verify")
    ResponseEntity<GuestAccess> verify(@Valid @RequestBody GuestChallengeService.Proof proof, HttpServletRequest request) {
        throttle.use("verify:network:" + com.transitandtile.ops.RatePeer.of(request), 30, 60);
        var verified = challenges.verify(proof, session.nonce(request));
        if (verified == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired code.");
        request.changeSessionId();
        boolean cancel = verified.purpose() == GuestChallengeService.Purpose.CANCEL;
        session.grant(request, verified.reference(), cancel);
        return privateResponse(HttpStatus.OK,
                new GuestAccess(bookings.read(verified.reference(), null, verified.reference()), cancel));
    }

    private AccountService.Actor customer(HttpServletRequest request) {
        var actor = session.actor(request);
        if (actor == null) throw AccountService.signIn();
        var profile = accounts.get(actor);
        if (!profile.role().equals("CUSTOMER"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Use a customer account for this action.");
        return actor;
    }

    private AccountService.Actor authorizedActor(HttpServletRequest request) {
        var actor = session.actor(request);
        if (actor != null) accounts.get(actor);
        return actor;
    }

    static String reference(String value) {
        if (!value.matches("[A-Za-z0-9-]{1,30}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid booking reference format.");
        return value.toUpperCase(Locale.ROOT);
    }

    private static <T> ResponseEntity<T> privateResponse(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
