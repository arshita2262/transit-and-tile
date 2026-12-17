package com.transitandtile.pricing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.entity.RoomType;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.repository.RoomTypeRepository;
import com.transitandtile.service.StayDateRules;
import com.transitandtile.stay.StayStore;
import jakarta.validation.constraints.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class QuoteService {
    public record Cart(@NotNull @Positive Long roomTypeId, @NotNull LocalDate checkIn, @NotNull LocalDate checkOut,
                       @Min(1) @Max(30) Integer partySize, @Size(max=32) String coupon) {}
    public record Terms(long policyVersion, String cancellationPolicy, OffsetDateTime cancellationDeadline,
                        String timeZone, String checkInTime, String checkOutTime, String hotelName, String roomName) {}
    public record Quote(String token, Instant expiresAt, String coupon, PriceEngine.Breakdown price, Terms terms) {}
    record Binding(long room, LocalDate start, LocalDate end, int guests, String coupon, Instant expires, String fingerprint) {}
    record Material(PriceEngine.Breakdown price, Terms terms) {}

    public static final class Changed extends RuntimeException {
        private final Quote quote;
        Changed(String message,Quote quote) { super(message);this.quote=quote; }
        public Quote quote() { return quote; }
    }

    private final RoomTypeRepository rooms;
    private final Clock clock;
    private final StayDateRules dates;
    private final StayStore stays;
    private final PriceStore store;
    private final PriceEngine engine;
    private final ObjectMapper json;
    private final byte[] signingKey;
    private final byte[] previousKey;

    QuoteService(RoomTypeRepository rooms, Clock clock, StayDateRules dates, StayStore stays, PriceStore store,
                 PriceEngine engine, ObjectMapper json, org.springframework.core.env.Environment environment,
                 @Value("${transit.quote-signing-key:}") String config,
                 @Value("${transit.quote-previous-signing-key:}") String previous) {
        this.rooms=rooms;this.clock=clock;this.dates=dates;this.stays=stays;this.store=store;this.engine=engine;this.json=json;
        if (config.isBlank()) {
            if (!environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local","ci")))
                throw new IllegalArgumentException("Configure a stable quote-signing key for this environment.");
            this.signingKey=new byte[32];
            new SecureRandom().nextBytes(signingKey);
        } else {
            this.signingKey=key(config);
        }
        this.previousKey=previous.isBlank() ? null : key(previous);
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Quote issue(Cart cart) {
        RoomType room=rooms.findById(cart.roomTypeId())
                .filter(r->r.isActive()&&r.getHotel().isActive())
                .orElseThrow(()->new ResourceNotFoundException("Room type",cart.roomTypeId()));
        dates.validate(cart.checkIn(),cart.checkOut(),ZoneId.of(room.getHotel().getHotelZone()));
        int guests=cart.partySize()==null ? 1 : cart.partySize();
        validateGuests(room,guests);
        String coupon=canonicalCoupon(cart.coupon());
        return issue(room,cart.checkIn(),cart.checkOut(),guests,coupon);
    }

    private Quote issue(RoomType room,LocalDate start,LocalDate end,int guests,String coupon) {
        return createQuote(room,start,end,guests,coupon,material(room,start,end,coupon));
    }

    private Quote createQuote(RoomType room,LocalDate start,LocalDate end,int guests,String coupon,Material price) {
        Instant expires=clock.instant().plusSeconds(600);
        var binding=new Binding(room.getId(),start,end,guests,coupon,expires,fingerprint(price));
        try {
            byte[] bytes=json.writeValueAsBytes(binding);
            var encoder=Base64.getUrlEncoder().withoutPadding();
            return new Quote(encoder.encodeToString(bytes)+"."+encoder.encodeToString(sign(bytes,signingKey)),expires,coupon,price.price(),price.terms());
        } catch(com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Could not issue the quote.",e); }
    }

    /** Caller holds the category lock and has revalidated dates and stock. */
    public PriceEngine.Breakdown validateAccepted(RoomType room,LocalDate start,LocalDate end,int guests,String token) {
        if (token==null || token.isBlank())
            throw new Changed("Review a current price quote before confirming.",issue(room,start,end,guests,null));
        var accepted=read(token);
        if (accepted.room()!=room.getId() || !accepted.start().equals(start) || !accepted.end().equals(end) || accepted.guests()!=guests)
            throw new Changed("This quote is for different dates, room or guests.",issue(room,start,end,guests,null));
        Material current;
        try { current=material(room,start,end,accepted.coupon()); }
        catch(PriceEngine.InvalidCoupon e) {
            throw new Changed("The coupon is no longer available. Review the price without it.",issue(room,start,end,guests,null));
        }
        if (!clock.instant().isBefore(accepted.expires()))
            throw new Changed("Your quote expired. Review the fresh price before confirming.",createQuote(room,start,end,guests,accepted.coupon(),current));
        if (!fingerprint(current).equals(accepted.fingerprint()))
            throw new Changed("The price or room terms changed. Review the new quote before confirming.",
                    createQuote(room,start,end,guests,accepted.coupon(),current));
        return current.price();
    }

    public String intentFingerprint(String token) {
        if (token==null || token.isBlank()) return null;
        var binding=read(token);
        return binding.room()+"|"+binding.start()+"|"+binding.end()+"|"+binding.guests()+"|"
                +binding.fingerprint()+"|"+Objects.toString(binding.coupon(),"");
    }

    public PriceEngine.Breakdown preview(RoomType room,LocalDate start,LocalDate end) {
        return price(room,start,end,null);
    }

    private PriceEngine.Breakdown price(RoomType room,LocalDate start,LocalDate end,String coupon) {
        return engine.price(room.getPricePerNight(),room.getHotel().getWeekendMask(),start,end,
                store.forDates(room.getId(),start,end),coupon);
    }

    private Material material(RoomType room,LocalDate start,LocalDate end,String coupon) {
        var hotel=room.getHotel();var zone=ZoneId.of(hotel.getHotelZone());
        var policy=stays.policy(room.getCancellationPolicyId());
        var terms=new Terms(policy.id(),policy.description(zone),policy.deadline(start,hotel.getCheckInTime(),zone),zone.getId(),
                hotel.getCheckInTime().toString(),hotel.getCheckOutTime().toString(),hotel.getName(),room.getRoomName());
        return new Material(price(room,start,end,coupon),terms);
    }

    static String canonicalCoupon(String input) {
        if (input==null || input.isBlank()) return null;
        String code=input.strip().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_-]{1,31}")) throw new PriceEngine.InvalidCoupon();
        return code;
    }

    private static void validateGuests(RoomType room,int number) {
        if (number<1 || number>room.getCapacity()) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "This room category does not fit the selected party.");
    }

    private Binding read(String token) {
        try {
            if (token.length()>2048) throw new IllegalArgumentException("Oversized quote");
            String[] parts=token.split("\\.",-1);
            if (parts.length!=2) throw new IllegalArgumentException("Malformed quote");
            var decoder=Base64.getUrlDecoder(); byte[] content=decoder.decode(parts[0]);byte[] mac=decoder.decode(parts[1]);
            if (!MessageDigest.isEqual(mac,sign(content,signingKey))
                    && (previousKey==null || !MessageDigest.isEqual(mac,sign(content,previousKey)))) throw new IllegalArgumentException("Unverified quote");
            return json.readValue(content,Binding.class);
        } catch(IllegalArgumentException|java.io.IOException e) {
            throw new Changed("This quote could not be verified. Request a new price quote.",null);
        }
    }

    private String fingerprint(Material material) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(material))); }
        catch(GeneralSecurityException|com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Cannot identify pricing terms.",e); }
    }

    private static byte[] key(String encoded) {
        byte[] result=Base64.getDecoder().decode(encoded);
        if(result.length<32)throw new IllegalArgumentException("Quote signing configuration requires at least 32 random bytes.");
        return result;
    }

    private static byte[] sign(byte[] content, byte[] key) {
        try {
            var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));
            return mac.doFinal(content);
        } catch(GeneralSecurityException e) {throw new IllegalStateException("Cannot authenticate pricing terms.",e);}
    }
}
