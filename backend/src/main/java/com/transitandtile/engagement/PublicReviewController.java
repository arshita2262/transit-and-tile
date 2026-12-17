package com.transitandtile.engagement;

import com.transitandtile.auth.AdminAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class PublicReviewController {
    record Moderation(@NotNull @PositiveOrZero Long version,@NotNull Boolean hidden,@NotBlank @Size(max=300) String reason) {}
    private final EngagementService engagement;
    private final AdminAccess access;
    PublicReviewController(EngagementService engagement,AdminAccess access){this.engagement=engagement;this.access=access;}

    @GetMapping("/hotels/{hotel}/reviews")
    ResponseEntity<EngagementService.PublicPage> reviews(@PathVariable long hotel,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="8") int size){
        return noStore(engagement.publicReviews(hotel,page,size));
    }

    @GetMapping("/admin/reviews")
    ResponseEntity<EngagementService.ModerationPage> queue(@RequestParam(defaultValue="PUBLISHED") EngagementService.ReviewState state,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest request){
        access.require(request);
        return noStore(engagement.moderation(state,page,size));
    }

    @PatchMapping("/admin/reviews/{id}")
    ResponseEntity<EngagementService.ModerationReview> moderate(@PathVariable long id,@Valid @RequestBody Moderation form,
            HttpServletRequest request){
        return noStore(engagement.moderate(access.requireRecentProof(request).id(),id,form.version(),form.hidden(),form.reason()));
    }

    private static <T> ResponseEntity<T> noStore(T result){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
}
