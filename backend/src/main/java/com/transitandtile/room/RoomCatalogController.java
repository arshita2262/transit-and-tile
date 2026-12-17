package com.transitandtile.room;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class RoomCatalogController {
    private final RoomCatalogService rooms;
    RoomCatalogController(RoomCatalogService rooms) { this.rooms = rooms; }

    @GetMapping("/hotels/{hotelId}/rooms")
    RoomCatalogService.Comparison comparison(@PathVariable long hotelId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(defaultValue="1") int guests) {
        return rooms.compare(hotelId, checkIn, checkOut, guests);
    }

    @GetMapping("/rooms/{roomId}/availability")
    RoomOffer available(@PathVariable long roomId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(defaultValue="1") int guests) {
        return rooms.availability(roomId, checkIn, checkOut, guests);
    }
}
