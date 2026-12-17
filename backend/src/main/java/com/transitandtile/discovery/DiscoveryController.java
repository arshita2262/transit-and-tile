package com.transitandtile.discovery;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/hotel-search")
class DiscoveryController {
    private final DatedSearchService service;
    DiscoveryController(DatedSearchService service){this.service=service;}

    @GetMapping
    ResponseEntity<DatedSearchService.Page> search(
            @RequestParam(required=false) String location,@RequestParam(required=false) LocalDate checkIn,
            @RequestParam(required=false) LocalDate checkOut,@RequestParam(defaultValue="1") int guests,
            @RequestParam(required=false) BigDecimal minPrice,@RequestParam(required=false) BigDecimal maxPrice,
            @RequestParam(required=false) Integer stars,@RequestParam(required=false) BigDecimal minRating,
            @RequestParam(required=false) String propertyType,@RequestParam(required=false) String category,
            @RequestParam(name="amenity",required=false) List<String> amenities,
            @RequestParam(defaultValue="false") boolean freeCancellation,@RequestParam(defaultValue="false") boolean availableOnly,
            @RequestParam(defaultValue="relevance") String sort,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="10") int size){
        var query=new DatedSearchService.Query(location,checkIn,checkOut,guests,minPrice,maxPrice,stars,minRating,propertyType,category,
                amenities,freeCancellation,availableOnly,DatedSearchService.Sort.parse(sort),page,size);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.search(query));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String,Object>> incomplete(){
        return ResponseEntity.status(503).cacheControl(CacheControl.noStore())
                .body(Map.of("code","SEARCH_RETRY","message","Couldn’t check all matching stays. Try searching again."));
    }
}
