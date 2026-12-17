package com.transitandtile.admin;

import com.transitandtile.auth.AdminAccess;
import com.transitandtile.analytics.OperationalReports;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin")
class AdminCatalogController {
    record Proof(@NotBlank @Size(max=72) String password) {}
    record Capacity(@NotNull LocalDate effectiveFrom,@Min(1) @Max(10000) int units,
                    @NotNull @PositiveOrZero Long version,@NotBlank @Size(max=300) String reason) {}
    record Block(@NotNull LocalDate from,@NotNull LocalDate to,@Min(1) @Max(10000) int units,
                 @NotNull @PositiveOrZero Long version,@NotBlank @Size(max=300) String reason) {}
    record Release(@NotNull @PositiveOrZero Long version,@NotBlank @Size(max=300) String reason) {}
    record State(@NotNull @Pattern(regexp="ACTIVE|DISABLED") String state,
                 @NotNull @PositiveOrZero Long version,@NotBlank @Size(max=300) String reason) {}

    private final AdminAccess access;
    private final AdminCatalogService catalog;
    private final AdminStockService stock;
    private final CatalogMediaService media;
    private final AuditWriter audit;
    private final OperationalReports reports;
    private final ObjectMapper json;
    AdminCatalogController(AdminAccess access,AdminCatalogService catalog,AdminStockService stock,CatalogMediaService media,
                           AuditWriter audit,OperationalReports reports,ObjectMapper json){
        this.access=access;this.catalog=catalog;this.stock=stock;this.media=media;this.audit=audit;this.reports=reports;this.json=json;
    }

    @PostMapping("/reauthenticate")
    ResponseEntity<Void> reauthenticate(@Valid @RequestBody Proof proof,HttpServletRequest request){
        access.reconfirm(request,proof.password());return ResponseEntity.noContent().build();
    }

    @GetMapping("/overview")
    ResponseEntity<?> overview(@RequestParam(required=false) Long hotelId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(defaultValue="false") boolean includeVerified,HttpServletRequest request){
        access.require(request);
        var summary=catalog.overview(hotelId,day);
        if(!includeVerified)return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(summary);
        ObjectNode output=json.valueToTree(summary);
        try{
            var result=reports.report(summary.day().minusDays(7),summary.day(),hotelId,null,OperationalReports.Grain.MONTH,null);
            output.set("verifiedMetrics",json.valueToTree(result.overview()));
        }catch(org.springframework.web.server.ResponseStatusException unavailable){
            // A paused/insufficient report must not remove routine schedule data.
            if(unavailable.getStatusCode()!=HttpStatus.SERVICE_UNAVAILABLE&&unavailable.getStatusCode()!=HttpStatus.BAD_REQUEST)throw unavailable;
            output.putNull("verifiedMetrics");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(output);
    }
    @GetMapping("/hotels")
    AdminCatalogService.Page<AdminCatalogService.HotelLine> hotels(@RequestParam(required=false) String q,
            @RequestParam(required=false) Boolean active,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size,HttpServletRequest request){
        access.require(request);return catalog.hotels(q,active,page,size);
    }
    @GetMapping("/hotels/{id}")
    AdminCatalogService.HotelView hotel(@PathVariable long id,HttpServletRequest request){
        access.require(request);return catalog.hotel(id);
    }
    @PostMapping("/hotels")
    ResponseEntity<AdminCatalogService.HotelView> createHotel(@Valid @RequestBody AdminCatalogService.HotelForm input,HttpServletRequest request){
        return created(catalog.createHotel(access.requireRecentProof(request).id(),input));
    }
    @PatchMapping("/hotels/{id}")
    AdminCatalogService.HotelView editHotel(@PathVariable long id,@Valid @RequestBody AdminCatalogService.HotelForm input,HttpServletRequest request){
        return catalog.editHotel(access.requireRecentProof(request).id(),id,input);
    }
    @PostMapping("/hotels/{id}/rooms")
    ResponseEntity<AdminCatalogService.RoomView> createRoom(@PathVariable long id,@Valid @RequestBody AdminCatalogService.RoomForm input,HttpServletRequest request){
        return created(catalog.createRoom(access.requireRecentProof(request).id(),id,input));
    }
    @PatchMapping("/rooms/{id}")
    AdminCatalogService.RoomView editRoom(@PathVariable long id,@Valid @RequestBody AdminCatalogService.RoomForm input,HttpServletRequest request){
        return catalog.editRoom(access.requireRecentProof(request).id(),id,input);
    }
    @GetMapping("/rooms/{id}/calendar")
    AdminStockService.Calendar calendar(@PathVariable long id,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,HttpServletRequest request){
        access.require(request);return stock.calendar(id,from,to);
    }
    @PutMapping("/rooms/{id}/capacity")
    AdminStockService.StockChange capacity(@PathVariable long id,@Valid @RequestBody Capacity input,HttpServletRequest request){
        return stock.capacity(access.requireRecentProof(request).id(),id,input.version(),input.effectiveFrom(),input.units(),input.reason());
    }
    @PostMapping("/rooms/{id}/blocks")
    ResponseEntity<AdminStockService.BlockChange> block(@PathVariable long id,@Valid @RequestBody Block input,HttpServletRequest request){
        return created(stock.block(access.require(request).id(),id,input.version(),input.from(),input.to(),input.units(),input.reason()));
    }
    @PatchMapping("/blocks/{id}")
    AdminStockService.BlockChange release(@PathVariable long id,@Valid @RequestBody Release input,HttpServletRequest request){
        return stock.release(access.require(request).id(),id,input.version(),input.reason());
    }
    @PostMapping(path="/assets",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<CatalogMediaService.Asset> upload(@RequestParam(required=false) Long hotelId,@RequestParam(required=false) Long roomId,
            @RequestParam long version,@RequestParam String alt,@RequestParam(defaultValue="0") int position,
            @RequestParam String reason,@RequestParam MultipartFile file,HttpServletRequest request){
        return created(media.upload(access.requireRecentProof(request).id(),hotelId,roomId,version,file,alt,position,reason));
    }
    @GetMapping("/assets/{key}")
    ResponseEntity<byte[]> previewPhoto(@PathVariable String key,HttpServletRequest request){
        access.require(request);return CatalogMediaController.photo(media.read(key,true));
    }
    @GetMapping("/users")
    AdminCatalogService.Page<AdminCatalogService.UserRow> users(@RequestParam(required=false) String q,@RequestParam(required=false) String state,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest request){
        access.require(request);return catalog.users(q,state,page,size);
    }
    @PatchMapping("/users/{id}")
    AdminCatalogService.UserRow state(@PathVariable long id,@Valid @RequestBody State input,HttpServletRequest request){
        return catalog.userState(access.requireRecentProof(request).id(),id,input.version(),input.state(),input.reason());
    }
    @GetMapping("/audit")
    AuditWriter.EventPage audit(@RequestParam(required=false) Long actor,@RequestParam(required=false) String resource,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,@RequestParam(required=false) Long before,
            @RequestParam(defaultValue="20") int size,HttpServletRequest request){
        return audit.view(access.require(request).id(),actor,resource,from,to,before,size);
    }

    private static <T> ResponseEntity<T> created(T body){return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);}
}

@RestController
class CatalogMediaController {
    private final CatalogMediaService media;
    CatalogMediaController(CatalogMediaService media){this.media=media;}
    @GetMapping("/api/v1/catalog-media/{key}")
    ResponseEntity<byte[]> publicPhoto(@PathVariable String key){return photo(media.read(key,false));}
    static ResponseEntity<byte[]> photo(CatalogMediaService.Bytes image){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(image.contentType())).body(image.body());
    }
}
