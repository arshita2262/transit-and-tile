package com.transitandtile.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.transitandtile.entity.BookedTerms;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@ActiveProfiles("ci")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DiscoveryWorkflowIntegrationTest {
    private static final ZoneId HOTEL_ZONE=ZoneId.of("Asia/Kolkata");
    private static final String STAFF="discovery-staff-fixture@example.test";
    private static final String PASS="Fictional fixture passphrase 6791";
    record Browser(MockHttpSession session,String csrf,long id,String email) {}
    record Fixture(long hotel,long room,String name,String city) {}
    record Stay(long id,String ref) {}

    @Autowired MockMvc http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder password;

    @DynamicPropertySource static void database(DynamicPropertyRegistry props){
        String mysqlUrl=System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql=mysqlUrl!=null&&mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if(mysqlUrl!=null&&!mysql)throw new IllegalStateException("Expected isolated CI MySQL.");
        String url=mysql?mysqlUrl:"jdbc:h2:mem:phase6_discovery;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String user=mysql?"transit_ci":"sa",secret=mysql?"transit_ci_local_only":"";
        props.add("spring.datasource.url",()->url);
        props.add("spring.datasource.driver-class-name",()->mysql?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        props.add("spring.datasource.username",()->user);props.add("spring.datasource.password",()->secret);
        props.add("spring.flyway.user",()->user);props.add("spring.flyway.password",()->secret);
        props.add("spring.jpa.properties.hibernate.dialect",()->mysql?"org.hibernate.dialect.MySQLDialect":"org.hibernate.dialect.H2Dialect");
    }

    @BeforeAll void staff(){
        jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                STAFF,"Fictional staff reviewer",password.encode(PASS));
    }

    @Test void filtersStockPriceCapacityAndAmenitiesBeforeExactStablePages()throws Exception{
        String city=city();
        var sold=hotel(city,"Sold",4,2,"750.00",true);
        var first=hotel(city,"First",4,2,"900.00",true);
        var second=hotel(city,"Second",4,2,"900.00",true);
        var third=hotel(city,"Third",5,4,"950.00",true);
        hotel(city,"Inactive",4,2,"700.00",false);
        hotel(city,"Tiny",4,1,"400.00",true);
        var owner=customer();
        var from=LocalDate.now(HOTEL_ZONE).plusDays(20);var until=from.plusDays(2);
        booking(sold,owner.id,"CONFIRMED",from,until);
        jdbc.update("""
                INSERT INTO pricing_rule(room_type_id,rule_kind,label,starts_on,ends_before,priority,rule_value,minimum_nights,created_by,created_at)
                VALUES (?,'DATE_SPECIFIC','Fixture night special',?,?,15,1100.00,1,?,CURRENT_TIMESTAMP)
                """,first.room,from,from.plusDays(1),owner.id);
        jdbc.update("INSERT INTO amenity_link (room_type_id,code,label) VALUES (?, 'legacy-pool-code','Pool')",first.room);
        jdbc.update("INSERT INTO amenity_link (room_type_id,code,label) VALUES (?, 'legacy-pool-copy','pool')",second.room);

        var query=get("/api/v1/hotel-search").param("location","  "+city.toUpperCase(Locale.ROOT)+"  ")
                .param("checkIn",from.toString()).param("checkOut",until.toString()).param("guests","2")
                .param("stars","4").param("amenity",amenity("wifi"),amenity("Pool"))
                .param("minPrice","1750").param("maxPrice","2050").param("availableOnly","true").param("sort","price-asc").param("size","1");
        var page0=response(query,200);
        assertThat(page0.path("total").asInt()).isEqualTo(2);
        assertThat(page0.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.path("priceBasis").asText()).isEqualTo("STAY_TOTAL");
        assertThat(page0.path("items").get(0).path("id").asLong()).isEqualTo(second.hotel);
        assertThat(page0.path("items").get(0).path("offer").path("price").decimalValue()).isEqualByComparingTo("1800");
        var page1=response(query.param("page","1"),200);
        assertThat(page1.path("items").get(0).path("id").asLong()).isEqualTo(first.hotel);
        assertThat(page1.path("items").get(0).path("offer").path("price").decimalValue()).isEqualByComparingTo("2000");
        assertThat(page1.path("items").get(0).path("verifiedRating").path("count").asLong()).isZero();
        assertThat(page1.path("filters").path("amenities").findValuesAsText("code").stream().filter(amenity("pool")::equals).count()).isOne();
        assertThat(response(get("/api/v1/hotel-search").param("location",city).param("availableOnly","true"),400).path("message").asText())
                .contains("dates");
        var undated=response(get("/api/v1/hotel-search").param("location",city).param("guests","4").param("maxPrice","970"),200);
        assertThat(undated.path("priceBasis").asText()).isEqualTo("BASE_NIGHT");
        assertThat(undated.path("items").get(0).path("id").asLong()).isEqualTo(third.hotel);
        assertThat(response(get("/api/v1/hotel-search").param("location","%_"),200).path("total").asInt()).isZero();
    }

    @Test void exactRatingsDriveFiltersAndSortingWithoutCountingDemoScores()throws Exception{
        String city=city();
        var lower=hotel(city,"Lower",4,2,"1000",true);
        var higher=hotel(city,"Higher",4,2,"1000",true);
        var unreviewed=hotel(city,"Demo only",4,2,"1000",true);
        long author=customer().id;
        var then=LocalDate.now(HOTEL_ZONE).minusDays(10);
        for(int i=0;i<8;i++){
            if(i<7)seedVote(lower,author,i==0?4:5,then);
            seedVote(higher,author,i==0?4:5,then);
        }
        var rated=response(get("/api/v1/hotel-search").param("location",city).param("sort","rating-desc"),200);
        assertThat(rated.path("items").get(0).path("id").asLong()).isEqualTo(higher.hotel);
        assertThat(rated.path("items").get(1).path("id").asLong()).isEqualTo(lower.hotel);
        assertThat(rated.path("items").get(2).path("id").asLong()).isEqualTo(unreviewed.hotel);
        assertThat(rated.path("items").get(0).path("verifiedRating").path("average").decimalValue()).isEqualByComparingTo("4.9");
        assertThat(rated.path("items").get(1).path("verifiedRating").path("average").decimalValue()).isEqualByComparingTo("4.9");
        assertThat(response(get("/api/v1/hotel-search").param("location",city).param("minRating","4.9"),200).path("total").asInt()).isZero();
        assertThat(response(get("/api/v1/hotel-search").param("location",city).param("minRating","4.87"),200).path("total").asInt()).isOne();
        var popular=response(get("/api/v1/hotel-search").param("location",city).param("sort","most-booked"),200);
        assertThat(popular.path("items").get(0).path("id").asLong()).isEqualTo(higher.hotel);
    }

    @Test void unknownCannotPassAvailableOnlyAndLatePagesRemainValid()throws Exception{
        String city=city();var normal=hotel(city,"Known",3,2,"1000",true);
        var unpriceable=hotel(city,"Unavailable price",3,2,"900000000000.00",true);
        LocalDate begin=LocalDate.now(HOTEL_ZONE).plusDays(10);
        var query=get("/api/v1/hotel-search").param("location",city).param("checkIn",begin.toString()).param("checkOut",begin.plusDays(2).toString());
        var mixed=response(query,200);
        assertThat(mixed.path("total").asInt()).isEqualTo(2);
        assertThat(mixed.path("includesUnknown").asBoolean()).isTrue();
        for(var item:mixed.path("items"))if(item.path("id").asLong()==unpriceable.hotel){
            assertThat(item.path("offer").path("state").asText()).isEqualTo("UNKNOWN");
            assertThat(item.path("offer").path("price").isNull()).isTrue();
        }
        var strict=response(query.param("availableOnly","true"),200);
        assertThat(strict.path("total").asInt()).isOne();
        assertThat(strict.path("items").get(0).path("id").asLong()).isEqualTo(normal.hotel);
        var tail=response(get("/api/v1/hotel-search").param("location",city).param("page","151").param("size","1"),200);
        assertThat(tail.path("total").asInt()).isEqualTo(2);
        assertThat(tail.path("items").size()).isZero();
    }

    @Test void savingTwiceIsIdempotentAndAnotherAccountCannotReadOrRemoveTheBookmark()throws Exception{
        var property=hotel(city(),"Save me",3,2,"1000",true);
        var one=customer();var outsider=customer();
        send(put("/api/v1/me/favorites/{id}",property.hotel),open(null),Map.of(),401);
        for(int i=0;i<2;i++)send(put("/api/v1/me/favorites/{id}",property.hotel),one,Map.of(),204);
        send(delete("/api/v1/me/favorites/{id}",property.hotel),outsider,Map.of(),204);
        var bookmarks=response(get("/api/v1/me/favorites").session(one.session),200);
        assertThat(bookmarks.path("total").asInt()).isOne();
        assertThat(bookmarks.path("items").get(0).path("hotelId").asLong()).isEqualTo(property.hotel);
        assertThat(response(get("/api/v1/me/favorites/status").session(outsider.session).param("hotelId",Long.toString(property.hotel)),200)
                .path("savedIds").size()).isZero();
        send(delete("/api/v1/me/favorites/{id}",property.hotel),one,Map.of(),204);
        assertThat(response(get("/api/v1/me/favorites").session(one.session),200).path("total").asInt()).isZero();
    }

    @Test void onlyARealOwnerCanReviewAndModerationNeverChangesTheRating()throws Exception{
        var property=hotel(city(),"Review me",4,2,"850",true);
        var owner=customer();var stranger=customer();var staff=login(STAFF);var day=LocalDate.now(HOTEL_ZONE).minusDays(4);
        var unowned=booking(property,null,"CHECKED_OUT",day,day.plusDays(2));
        var checked=booking(property,owner.id,"CHECKED_OUT",day,day.plusDays(2));
        var upcoming=booking(property,owner.id,"CONFIRMED",day.plusDays(10),day.plusDays(12));
        var draft=Map.of("score",5,"text","Clean room. Literal <b>plain words</b>.");
        send(put("/api/v1/me/bookings/{ref}/review",checked.ref),open(null),draft,401);
        send(put("/api/v1/me/bookings/{ref}/review",checked.ref),stranger,draft,404);
        send(put("/api/v1/me/bookings/{ref}/review",unowned.ref),owner,draft,404);
        send(put("/api/v1/me/bookings/{ref}/review",upcoming.ref),owner,draft,409);
        var published=send(put("/api/v1/me/bookings/{ref}/review",checked.ref),owner,draft,200);
        long review=published.path("id").asLong();
        send(put("/api/v1/me/bookings/{ref}/review",checked.ref),owner,draft,409);
        var visible=publicReviews(property);
        assertThat(visible.path("rating").path("count").asInt()).isOne();
        assertThat(visible.path("items").get(0).path("text").asText()).contains("<b>plain words</b>");
        assertThat(visible.toString()).doesNotContain(checked.ref,owner.email);
        var hide=Map.of("version",0,"hidden",true,"reason","Fixture moderation","score",1);
        send(patch("/api/v1/admin/reviews/{id}",review),stranger,hide,403);
        var hidden=send(patch("/api/v1/admin/reviews/{id}",review),staff,hide,200);
        assertThat(hidden.path("score").asInt()).isEqualTo(5);
        assertThat(publicReviews(property).path("rating").path("count").asInt()).isZero();
        var edited=send(put("/api/v1/me/bookings/{ref}/review",checked.ref),owner,Map.of("version",1,"score",4,"text","Revised fixture text."),200);
        assertThat(edited.path("state").asText()).isEqualTo("HIDDEN");
        send(patch("/api/v1/admin/reviews/{id}",review),staff,Map.of("version",1,"hidden",false,"reason","Stale fixture"),409);
        send(patch("/api/v1/admin/reviews/{id}",review),staff,Map.of("version",2,"hidden",false,"reason","Fixture restoration"),200);
        assertThat(publicReviews(property).path("rating").path("average").decimalValue()).isEqualByComparingTo("4.0");
        send(post("/api/v1/me/bookings/{ref}/review/withdraw",checked.ref),owner,Map.of("version",3),200);
        send(patch("/api/v1/admin/reviews/{id}",review),staff,Map.of("version",4,"hidden",false,"reason","Respect withdrawal"),409);
        assertThat(publicReviews(property).path("rating").path("count").asInt()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE resource='REVIEW' AND resource_key=?",Long.class,Long.toString(review))).isEqualTo(2);
    }

    @Test void concurrentFavoriteAndReviewAttemptsKeepOneRowPerAccountAndStay()throws Exception{
        checkRace();
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_FRESH_URL",matches=".+")
    void repeatingTheSaveAndReviewRaceInDisposableMySqlKeepsTheirUniqueness()throws Exception{
        checkRace();
    }

    private void checkRace()throws Exception{
        var property=hotel(city(),"Race",4,2,"950",true);
        var owner=customer();var second=login(owner.email);var day=LocalDate.now(HOTEL_ZONE).minusDays(3);
        var completed=booking(property,owner.id,"CHECKED_OUT",day,day.plusDays(1));
        assertThat(race(()->statusOf(put("/api/v1/me/favorites/{id}",property.hotel),owner,Map.of()),
                ()->statusOf(put("/api/v1/me/favorites/{id}",property.hotel),second,Map.of())))
                .containsExactlyInAnyOrder(204,204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_hotel WHERE user_id=? AND hotel_id=?",Long.class,owner.id,property.hotel)).isOne();
        var draft=Map.of("score",5,"text","Single verified opinion.");
        assertThat(race(()->statusOf(put("/api/v1/me/bookings/{ref}/review",completed.ref),owner,draft),
                ()->statusOf(put("/api/v1/me/bookings/{ref}/review",completed.ref),second,draft)))
                .containsExactlyInAnyOrder(200,409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM verified_review WHERE booking_id=?",Long.class,completed.id)).isOne();
    }

    private List<Integer> race(Callable<Integer> a,Callable<Integer> b)throws Exception{
        var threads=Executors.newFixedThreadPool(2);var latch=new CountDownLatch(1);
        try{
            var one=threads.submit(()->{latch.await();return a.call();});
            var two=threads.submit(()->{latch.await();return b.call();});
            latch.countDown();return List.of(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS));
        }finally{threads.shutdownNow();}
    }

    private Fixture hotel(String city,String label,int stars,int capacity,String price,boolean active){
        String name=city+" "+label;
        jdbc.update("""
                INSERT INTO hotel(name,location,description,amenities,rating,image_urls,check_in_time,check_out_time,cancellation_policy,
                                  city,property_type,stars,hotel_zone,active)
                VALUES (?,?,?,'["WiFi"]',5.0,'[]','14:00','11:00','Default',?,'Boutique',?,'Asia/Kolkata',?)
                """,name,city,"Fictional search fixture",city,stars,active);
        long id=jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name=?",Long.class,name);
        jdbc.update("""
                INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,active)
                VALUES (?,'Terrace Suite','Fictional suite',?,?,1,TRUE)
                """,id,new BigDecimal(price),capacity);
        long room=jdbc.queryForObject("SELECT room_type_id FROM room_type WHERE hotel_id=?",Long.class,id);
        return new Fixture(id,room,name,city);
    }

    private Stay booking(Fixture property,Long owner,String status,LocalDate from,LocalDate until)throws Exception{
        String ref="TT-F6-"+UUID.randomUUID().toString().replace("-","").substring(0,18).toUpperCase(Locale.ROOT);
        String cutoff=from.atTime(14,0).atZone(HOTEL_ZONE).minusHours(24).toOffsetDateTime().toString();
        String terms=json.writeValueAsString(new BookedTerms(property.name,property.city,"Terrace Suite",HOTEL_ZONE.getId(),
                "14:00","11:00","Fixture terms",cutoff,2,false));
        LocalDateTime arrived="CHECKED_OUT".equals(status)?from.atTime(9,0):null;
        LocalDateTime departed="CHECKED_OUT".equals(status)?until.atTime(7,0):null;
        jdbc.update("""
                INSERT INTO booking(room_type_id,booking_reference,customer_name,email,phone,check_in,check_out,price_per_night_at_booking,
                    total_amount,status,user_id,guest_count,booked_terms,arrived_at,departed_at,inventory_end,created_at)
                VALUES (?,?,'Fictional guest','stay-fixture@example.test','9876500319',?,?,1000.00,2000.00,?,?,2,?,?,?,?,?)
                """,property.room,ref,from,until,status,owner,terms,arrived,departed,departed==null?null:until,LocalDateTime.now(HOTEL_ZONE));
        return new Stay(jdbc.queryForObject("SELECT booking_id FROM booking WHERE booking_reference=?",Long.class,ref),ref);
    }

    private void seedVote(Fixture hotel,long author,int score,LocalDate day)throws Exception{
        var stay=booking(hotel,author,"CHECKED_OUT",day,day.plusDays(2));
        jdbc.update("""
                INSERT INTO verified_review(booking_id,hotel_id,author_id,score,review_text,review_state,created_at,updated_at)
                VALUES (?,?,?,?,'Fictional verified vote','PUBLISHED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """,stay.id,hotel.hotel,author,score);
    }

    private Browser customer()throws Exception{
        String email="f6-"+key()+"@example.test";
        send(post("/api/v1/auth/register"),open(null),Map.of("name","Fictional search guest","email",email,"password",PASS),201);
        return login(email);
    }

    private Browser login(String email)throws Exception{
        var result=http.perform(write(post("/api/v1/auth/login"),open(null),Map.of("email",email,"password",PASS)))
                .andExpect(status().isOk()).andReturn();
        var browser=open((MockHttpSession)result.getRequest().getSession(false));
        return new Browser(browser.session,browser.csrf,json.readTree(result.getResponse().getContentAsByteArray()).path("id").asLong(),email);
    }

    private Browser open(MockHttpSession session)throws Exception{
        var request=get("/api/v1/session");if(session!=null)request.session(session);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText(),0,null);
    }
    private JsonNode publicReviews(Fixture property)throws Exception{return response(get("/api/v1/hotels/{id}/reviews",property.hotel),200);}
    private int statusOf(MockHttpServletRequestBuilder request,Browser browser,Object body)throws Exception {
        return http.perform(write(request,browser,body)).andReturn().getResponse().getStatus();
    }
    private JsonNode send(MockHttpServletRequestBuilder request,Browser browser,Object body,int status)throws Exception{
        return response(write(request,browser,body),status);
    }
    private JsonNode response(MockHttpServletRequestBuilder request,int expected)throws Exception {
        return read(http.perform(request).andExpect(status().is(expected)).andReturn());
    }
    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser browser,Object body)throws Exception {
        return request.session(browser.session).header("X-CSRF-TOKEN",browser.csrf).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body));
    }
    private JsonNode read(MvcResult result)throws Exception{
        var bytes=result.getResponse().getContentAsByteArray();
        return bytes.length==0?json.createObjectNode():json.readTree(bytes);
    }
    private static String amenity(String label){return DatedSearchService.amenityCode(label);}
    private static String key(){return UUID.randomUUID().toString();}
    private static String city(){return "City"+key().substring(0,8);}
}
