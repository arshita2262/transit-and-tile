package com.transitandtile.discovery;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.pricing.*;
import com.transitandtile.service.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DatedSearchService {
    public enum State { AVAILABLE, UNAVAILABLE, UNKNOWN, UNDATED }
    public enum Sort {
        RELEVANCE, PRICE_ASC, PRICE_DESC, RATING_DESC, MOST_BOOKED;
        static Sort parse(String value) {
            try{return value==null?RELEVANCE:valueOf(value.toUpperCase(Locale.ROOT).replace('-','_'));}
            catch(IllegalArgumentException e){throw bad("Choose a supported sort order.");}
        }
    }
    public record Query(String destination,LocalDate checkIn,LocalDate checkOut,int party,
                        BigDecimal minPrice,BigDecimal maxPrice,Integer stars,BigDecimal minRating,
                        String type,String category,List<String> amenities,boolean freeCancellation,boolean availableOnly,
                        Sort sort,int page,int size) {
        public Query {
            destination=normalized(destination,120);
            if(destination.split(" ").length>12)throw bad("Use at most 12 destination or hotel name words.");
            type=normalized(type,32);category=normalized(category,100);
            if(checkIn!=null||checkOut!=null)StayDateRules.ordered(checkIn,checkOut);
            if(availableOnly&&checkIn==null)throw bad("Choose dates to filter by availability.");
            if(party<1||party>30||page<0||page>=MAX_CANDIDATES||size<1||size>24
                    ||(stars!=null&&(stars<1||stars>5)))throw bad("Check guest count, stars or page size.");
            if((minPrice!=null&&(minPrice.signum()<0||minPrice.compareTo(PriceEngine.MAX_MONEY)>0))
                    ||(maxPrice!=null&&(maxPrice.signum()<0||maxPrice.compareTo(PriceEngine.MAX_MONEY)>0))
                    ||(minPrice!=null&&maxPrice!=null&&minPrice.compareTo(maxPrice)>0)
                    ||(minRating!=null&&(minRating.signum()<0||minRating.compareTo(BigDecimal.valueOf(5))>0)))
                throw bad("Enter valid price and verified rating bounds.");
            amenities=amenities==null?List.of():List.copyOf(new LinkedHashSet<>(amenities));
            if(amenities.size()>12||amenities.stream().anyMatch(code->code==null||!code.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")))
                throw bad("Choose supported amenity codes.");
            sort=sort==null?Sort.RELEVANCE:sort;
        }
        boolean dated(){return checkIn!=null;}
        boolean priceFilter(){return minPrice!=null||maxPrice!=null;}
    }
    public record Rating(BigDecimal average,long count) {}
    public record Offer(long roomId,String name,State state,Integer freeRooms,BigDecimal price,boolean freeCancellation) {}
    public record Result(long id,String name,String location,String description,List<String> imageUrls,List<String> amenities,
                         Integer stars,String propertyType,Rating verifiedRating,long bookingsLast90Days,int availableCategories,Offer offer) {}
    public record Facet(String code,String label) {}
    public record Filters(List<Facet> amenities,List<String> propertyTypes,List<String> roomCategories) {}
    public record Page(List<Result> items,int total,int totalPages,int page,int size,String priceBasis,
                       LocalDate checkIn,LocalDate checkOut,int partySize,Filters filters,boolean includesUnknown) {}
    private record Ranked(Result result,int relevance,DiscoveryReadStore.Rating exactRating) {}

    private static final int MAX_CANDIDATES=1600;
    private final DiscoveryReadStore reads;
    private final PriceEngine engine;
    private final PriceStore rates;
    private final ObjectMapper json;
    private final Clock clock;

    DatedSearchService(DiscoveryReadStore reads,PriceEngine engine,PriceStore rates,ObjectMapper json,Clock clock){
        this.reads=reads;this.engine=engine;this.rates=rates;this.json=json;this.clock=clock;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=6)
    public Page search(Query q){
        var candidates=reads.candidates(q, MAX_CANDIDATES+1);
        if(candidates.size()>MAX_CANDIDATES)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "This search is too broad to check completely. Narrow it to a destination and retry.");
        var hotels=new LinkedHashSet<Long>();var rooms=new LinkedHashSet<Long>();
        candidates.forEach(c->{hotels.add(c.hotel());rooms.add(c.room());});
        if(candidates.isEmpty())return page(q,List.of(),new Filters(List.of(),List.of(),List.of()),false);
        Instant now=clock.instant();
        var ratings=reads.ratings(hotels);
        var popularity=reads.popularity(hotels,now.atZone(ZoneId.of("Asia/Kolkata")).minusDays(90).toLocalDateTime());
        var hotelAmenities=reads.amenities(hotels,true);
        var roomAmenities=reads.amenities(rooms,false);
        Map<Long,List<PricingRule>> pricing=q.dated()?rates.batchForDates(List.copyOf(rooms),q.checkIn(),q.checkOut()):Map.of();
        var stock=q.dated()?reads.stock(List.copyOf(rooms),q.checkIn(),q.checkOut()):null;
        var hotelOptions=new LinkedHashMap<Long,List<Offer>>();
        var property=new LinkedHashMap<Long,DiscoveryReadStore.Candidate>();
        var labels=new HashMap<Long,Map<String,String>>();
        var facets=new TreeMap<String,String>();
        var types=new TreeSet<String>();
        var categories=new TreeSet<String>();
        for(var c:candidates){
            property.putIfAbsent(c.hotel(),c);
            if(c.type()!=null&&!c.type().isBlank())types.add(c.type());
            categories.add(c.roomName());
            var same=labels.computeIfAbsent(c.hotel(),cannot->hotelAmenities(c,hotelAmenities.getOrDefault(c.hotel(),List.of())));
            var matched=new LinkedHashMap<>(same);
            for(var item:roomAmenities.getOrDefault(c.room(),List.of())){
                if(item.label()!=null&&!item.label().isBlank()){
                    matched.putIfAbsent(amenityCode(item.label()),item.label());
                }
            }
            matched.forEach((code,label)->facets.putIfAbsent(code,label));
            if(!matched.keySet().containsAll(q.amenities()))continue;
            var rawRating=ratings.get(c.hotel());
            if(q.minRating()!=null&&q.minRating().signum()>0&&(rawRating==null||rawRating.count()==0
                    ||BigDecimal.valueOf(rawRating.sum()).compareTo(q.minRating().multiply(BigDecimal.valueOf(rawRating.count())))<0))continue;

            var offer=offer(q,c,pricing.getOrDefault(c.room(),List.of()),stock,now);
            if(q.freeCancellation()&&!offer.freeCancellation())continue;
            if(q.availableOnly()&&offer.state()!=State.AVAILABLE)continue;
            if(q.priceFilter()&&offer.price()==null)
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Couldn’t check all matching prices. Narrow the search or retry.");
            if(q.minPrice()!=null&&offer.price().compareTo(q.minPrice())<0||q.maxPrice()!=null&&offer.price().compareTo(q.maxPrice())>0)continue;
            hotelOptions.computeIfAbsent(c.hotel(),key->new ArrayList<>()).add(offer);
        }

        var ranked=new ArrayList<Ranked>();
        boolean unknown=false;
        for(var entry:hotelOptions.entrySet()){
            var c=property.get(entry.getKey());
            var offers=entry.getValue();
            int count=(int)offers.stream().filter(o->o.state()==State.AVAILABLE).count();
            Offer selected=offers.stream().min(Comparator.comparingInt((Offer o)->rank(o.state()))
                    .thenComparing(Offer::price,Comparator.nullsLast(Comparator.naturalOrder())).thenComparingLong(Offer::roomId)).orElseThrow();
            unknown|=selected.state()==State.UNKNOWN;
            ranked.add(new Ranked(new Result(c.hotel(),c.name(),c.location(),c.description(),safePhotos(parse(c.photos())),
                    labels.get(c.hotel()).values().stream().distinct().toList(),c.stars(),c.type(),
                    rating(ratings.get(c.hotel())),popularity.getOrDefault(c.hotel(),0L),count,selected),relevance(q,c),ratings.get(c.hotel())));
        }
        ranked.sort(sort(q.sort()));
        var amenityFacets=new ArrayList<Facet>();
        facets.forEach((code,label)->amenityFacets.add(new Facet(code,label)));
        amenityFacets.sort(Comparator.comparing(Facet::label,String.CASE_INSENSITIVE_ORDER).thenComparing(Facet::code));
        int first=Math.min(q.page()*q.size(),ranked.size());int last=Math.min(first+q.size(),ranked.size());
        var selected=ranked.subList(first,last).stream().map(Ranked::result).toList();
        var photos=selected.isEmpty()?Map.<Long,List<String>>of():reads.photos(new LinkedHashSet<>(selected.stream().map(Result::id).toList()));
        var items=selected.stream().map(item->{
            var images=new LinkedHashSet<>(safePhotos(photos.getOrDefault(item.id(),List.of())));
            images.addAll(item.imageUrls());
            return new Result(item.id(),item.name(),item.location(),item.description(),List.copyOf(images),item.amenities(),item.stars(),
                    item.propertyType(),item.verifiedRating(),item.bookingsLast90Days(),item.availableCategories(),item.offer());
        }).toList();
        return new Page(items,ranked.size(),(ranked.size()+q.size()-1)/q.size(),q.page(),q.size(),q.dated()?"STAY_TOTAL":"BASE_NIGHT",
                q.checkIn(),q.checkOut(),q.party(),new Filters(List.copyOf(amenityFacets),List.copyOf(types),List.copyOf(categories)),unknown);
    }

    private Offer offer(Query q,DiscoveryReadStore.Candidate c,List<PricingRule> rules,DiscoveryReadStore.Stock stock,Instant now){
        boolean free="FREE_UNTIL".equals(c.policy());
        if(!q.dated())return new Offer(c.room(),c.roomName(),State.UNDATED,null,c.baseRate(),free);
        try{
            ZoneId zone=ZoneId.of(c.zone());
            free=free&&c.noticeHours()!=null&&!now.isAfter(q.checkIn().atTime(c.arrival()).atZone(zone).minusHours(c.noticeHours()).toInstant());
            int count=0;
            if(!q.checkIn().isBefore(now.atZone(zone).toLocalDate())){
                var tight=RoomInventory.tightestBatch(q.checkIn(),q.checkOut(),c.units(),stock.stays().getOrDefault(c.room(),List.of()),
                        stock.periods().getOrDefault(c.room(),List.of()),stock.blocks().getOrDefault(c.room(),List.of()));
                count=Math.max(0,tight.free());
            }
            var price=engine.price(c.baseRate(),c.weekendMask(),q.checkIn(),q.checkOut(),rules,null);
            return new Offer(c.room(),c.roomName(),count>0?State.AVAILABLE:State.UNAVAILABLE,count,price.total(),free);
        }catch(PriceEngine.InvalidAmount|DateTimeException unknown){return new Offer(c.room(),c.roomName(),State.UNKNOWN,null,null,free);}
    }

    private static int rank(State value){
        return switch(value){case AVAILABLE,UNDATED->0;case UNKNOWN->1;case UNAVAILABLE->2;};
    }
    private static int relevance(Query q,DiscoveryReadStore.Candidate c){
        if(q.destination().equals(normalized(c.name(),250)))return 4;
        if(q.destination().equals(normalized(c.city(),250)))return 3;
        if(normalized(c.name(),250).startsWith(q.destination()))return 2;
        return 1;
    }
    private static Comparator<Ranked> sort(Sort order){
        var low=Comparator.comparing((Ranked r)->r.result().offer().price(),Comparator.nullsLast(Comparator.naturalOrder()));
        var high=Comparator.comparing((Ranked r)->r.result().offer().price(),Comparator.nullsLast(Comparator.reverseOrder()));
        Comparator<Ranked> rating=(first,second)->{
            var a=first.exactRating();var b=second.exactRating();
            if(a==null||a.count()==0)return b==null||b.count()==0?0:1;
            if(b==null||b.count()==0)return -1;
            return BigInteger.valueOf(b.sum()).multiply(BigInteger.valueOf(a.count()))
                    .compareTo(BigInteger.valueOf(a.sum()).multiply(BigInteger.valueOf(b.count())));
        };
        return (switch(order){
            case RELEVANCE->Comparator.comparingInt(Ranked::relevance).reversed();
            case PRICE_ASC->low;case PRICE_DESC->high;case RATING_DESC->rating;
            case MOST_BOOKED->Comparator.comparingLong((Ranked r)->r.result().bookingsLast90Days()).reversed();
        }).thenComparingLong(r->r.result().id());
    }
    private LinkedHashMap<String,String> hotelAmenities(DiscoveryReadStore.Candidate c,List<DiscoveryReadStore.Amenity> rows){
        var items=new LinkedHashMap<String,String>();
        for(var a:rows)if(a.label()!=null&&!a.label().isBlank())items.putIfAbsent(amenityCode(a.label()),a.label().strip());
        if(items.isEmpty())for(String label:parse(c.amenities()))if(!label.isBlank())items.putIfAbsent(amenityCode(label),label.strip());
        return items;
    }
    private List<String> parse(String raw){
        if(raw==null||raw.isBlank())return List.of();
        try{return json.readValue(raw,new TypeReference<List<String>>(){}).stream().filter(Objects::nonNull).toList();}
        catch(com.fasterxml.jackson.core.JsonProcessingException malformed){return List.of();}
    }
    static List<String> safePhotos(List<String> input){
        return input.stream().filter(x->x!=null&&(x.matches("^/api/v1/catalog-media/[a-f0-9]{32}$")
                ||x.startsWith("https://") || x.startsWith("/img/"))).toList();
    }
    static String amenityCode(String label){
        return UUID.nameUUIDFromBytes(label.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)).toString();
    }
    private static Rating rating(DiscoveryReadStore.Rating result){
        if(result==null||result.count()==0)return new Rating(null,0);
        return new Rating(BigDecimal.valueOf(result.sum()).divide(BigDecimal.valueOf(result.count()),1,RoundingMode.HALF_UP),result.count());
    }
    private static Page page(Query q,List<Result> items,Filters filters,boolean unknown){
        return new Page(items,items.size(),0,q.page(),q.size(),q.dated()?"STAY_TOTAL":"BASE_NIGHT",
                q.checkIn(),q.checkOut(),q.party(),filters,unknown);
    }
    private static String normalized(String raw,int limit){
        if(raw==null)return "";
        var value=Normalizer.normalize(raw,Normalizer.Form.NFKC).strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);
        if(value.length()>limit||value.chars().anyMatch(Character::isISOControl))throw bad("This search filter is too long or contains invalid characters.");
        return value;
    }
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
}
