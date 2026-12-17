package com.transitandtile.auth;

import com.transitandtile.engagement.EngagementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Locale;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/me")
class CustomerEngagementController {
    record Draft(@NotNull @Min(1) @Max(5) Integer score,@NotBlank @Size(max=2000) String text,@PositiveOrZero Long version) {}
    record Version(@NotNull @PositiveOrZero Long version) {}
    private final EngagementService engagement;
    private final WebSession sessions;
    private final AccountService accounts;
    CustomerEngagementController(EngagementService engagement,WebSession sessions,AccountService accounts){
        this.engagement=engagement;this.sessions=sessions;this.accounts=accounts;
    }

    @GetMapping("/favorites")
    ResponseEntity<EngagementService.FavoritePage> favorites(@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="12") int size,HttpServletRequest request){
        return privateBody(engagement.favorites(customer(request).id(),page,size));
    }

    @GetMapping("/favorites/status")
    ResponseEntity<EngagementService.FavoriteStatus> flags(@RequestParam(name="hotelId") List<Long> ids,HttpServletRequest request){
        return privateBody(engagement.favoritesAt(customer(request).id(),ids));
    }

    @PutMapping("/favorites/{id}")
    ResponseEntity<Void> save(@PathVariable long id,HttpServletRequest request){return favorite(id,request,true);}

    @DeleteMapping("/favorites/{id}")
    ResponseEntity<Void> remove(@PathVariable long id,HttpServletRequest request){return favorite(id,request,false);}

    private ResponseEntity<Void> favorite(long hotel,HttpServletRequest request,boolean save){
        if(hotel<1)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid hotel.");
        var actor=customer(request);
        engagement.favorite(actor.id(),actor.sessionEpoch(),hotel,save);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/bookings/{reference}/review")
    ResponseEntity<EngagementService.Eligibility> review(@PathVariable String reference,HttpServletRequest request){
        return privateBody(engagement.review(customer(request).id(),canonical(reference)));
    }

    @PutMapping("/bookings/{reference}/review")
    ResponseEntity<EngagementService.OwnedReview> write(@PathVariable String reference,@Valid @RequestBody Draft draft,HttpServletRequest request){
        var actor=customer(request);
        return privateBody(engagement.saveReview(actor.id(),actor.sessionEpoch(),canonical(reference),draft.score(),draft.text(),draft.version()));
    }

    @PostMapping("/bookings/{reference}/review/withdraw")
    ResponseEntity<EngagementService.OwnedReview> withdraw(@PathVariable String reference,@Valid @RequestBody Version version,HttpServletRequest request){
        var actor=customer(request);
        return privateBody(engagement.withdraw(actor.id(),actor.sessionEpoch(),canonical(reference),version.version()));
    }

    private AccountService.Actor customer(HttpServletRequest request){
        var actor=sessions.actor(request);
        if(actor==null)throw AccountService.signIn();
        if(!"CUSTOMER".equals(accounts.get(actor).role()))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Use a customer account for this action.");
        return actor;
    }

    private static String canonical(String ref){
        if(ref==null||!ref.matches("[A-Za-z0-9-]{1,30}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a valid booking reference.");
        return ref.toUpperCase(Locale.ROOT);
    }

    private static <T> ResponseEntity<T> privateBody(T result){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
