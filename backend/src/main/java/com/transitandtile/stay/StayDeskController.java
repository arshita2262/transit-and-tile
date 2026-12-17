package com.transitandtile.stay;

import com.transitandtile.auth.AdminAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
class StayDeskController {
    record PolicyForm(@NotBlank @Size(max=100) String name, @NotNull PolicyVersion.Kind kind,
                      Integer noticeHours, @Positive Long supersedesId, @NotBlank @Size(max=300) String reason) {}
    record AssignForm(@NotNull @PositiveOrZero Long version, @NotNull @Positive Long policyId,
                      @NotBlank @Size(max=300) String reason) {}

    private final AdminAccess access;
    private final StayDeskService service;

    StayDeskController(AdminAccess access, StayDeskService service) { this.access = access; this.service = service; }

    @GetMapping("/stays")
    ResponseEntity<StayDeskService.Queue> queue(@RequestParam LocalDate day, @RequestParam(required=false) Long hotelId,
            @RequestParam(required=false) String reference, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="25") int size, HttpServletRequest req) {
        access.require(req);
        return privateResponse(HttpStatus.OK, service.queue(day, hotelId, reference, page, size));
    }

    @GetMapping("/stays/{reference}")
    ResponseEntity<StayDeskService.Detail> detail(@PathVariable String reference, HttpServletRequest req) {
        access.require(req);
        return privateResponse(HttpStatus.OK, service.detail(reference));
    }

    @PostMapping("/stays/{reference}/transitions")
    ResponseEntity<StayDeskService.Detail> change(@PathVariable String reference,
            @RequestHeader(name="Idempotency-Key", required=false) String key,
            @RequestBody TransitionService.Change change, HttpServletRequest req) {
        var staff = access.requireRecentProof(req);
        return privateResponse(HttpStatus.OK, service.transition(reference, staff.id(), change, key));
    }

    @GetMapping("/policies")
    ResponseEntity<StayDeskService.PolicyList> policies(@RequestParam(required=false) Long before, HttpServletRequest req) {
        access.require(req);
        return privateResponse(HttpStatus.OK, service.policies(before));
    }

    @PostMapping("/policies")
    ResponseEntity<PolicyVersion> policy(@Valid @RequestBody PolicyForm form, HttpServletRequest req) {
        var staff = access.requireRecentProof(req);
        return privateResponse(HttpStatus.CREATED, service.publish(staff.id(), form.name(), form.kind(),
                form.noticeHours(), form.supersedesId(), form.reason()));
    }

    @GetMapping("/rooms/{id}/policy")
    ResponseEntity<StayDeskService.RoomPolicy> roomPolicy(@PathVariable long id, HttpServletRequest req) {
        access.require(req);
        return privateResponse(HttpStatus.OK, service.roomPolicy(id));
    }

    @PutMapping("/rooms/{id}/policy")
    ResponseEntity<StayDeskService.RoomPolicy> assign(@PathVariable long id, @Valid @RequestBody AssignForm form,
            HttpServletRequest req) {
        var staff = access.requireRecentProof(req);
        return privateResponse(HttpStatus.OK, service.assign(staff.id(), id, form.version(), form.policyId(), form.reason()));
    }

    private static <T> ResponseEntity<T> privateResponse(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
