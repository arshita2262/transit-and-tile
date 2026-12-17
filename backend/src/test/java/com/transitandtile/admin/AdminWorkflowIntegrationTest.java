package com.transitandtile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@ActiveProfiles("ci")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminWorkflowIntegrationTest {
    record Browser(MockHttpSession session,String csrf) {}
    record Fixture(long hotel,long room) {}
    private static final String STAFF="phase3-http-admin@example.test";
    private static final String PASS="Isolated local fixture passphrase 3948";
    @Autowired MockMvc http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry props) {
        String mysqlUrl=System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql=mysqlUrl!=null&&mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if(mysqlUrl!=null&&!mysql)throw new IllegalStateException("Expected the isolated MySQL test database.");
        String url=mysql?mysqlUrl:"jdbc:h2:mem:phase3_admin;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String user=mysql?"transit_ci":"sa",password=mysql?"transit_ci_local_only":"";
        props.add("spring.datasource.url",()->url);
        props.add("spring.datasource.driver-class-name",()->mysql?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        props.add("spring.datasource.username",()->user);props.add("spring.datasource.password",()->password);
        props.add("spring.flyway.user",()->user);props.add("spring.flyway.password",()->password);
        props.add("spring.jpa.properties.hibernate.dialect",()->mysql?"org.hibernate.dialect.MySQLDialect":"org.hibernate.dialect.H2Dialect");
    }

    @BeforeAll void provision() {
        jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                STAFF,"Local fixture staff",passwords.encode(PASS));
    }

    @Test void onlyStaffCanAccessTheWorkspaceAndPublicSignupCannotGrantARole() throws Exception {
        http.perform(get("/api/v1/admin/overview")).andExpect(status().isUnauthorized());
        var customer=register("phase3-role-test@example.test");
        http.perform(get("/api/v1/admin/hotels").session(customer.session)).andExpect(status().isForbidden());
        http.perform(write(post("/api/v1/admin/hotels"),customer,hotel("Forbidden",0,false))).andExpect(status().isForbidden());
        var staff=login(STAFF);
        http.perform(get("/api/v1/admin/overview").session(staff.session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmedBookingValue").exists());
        http.perform(post("/api/v1/admin/hotels").session(staff.session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(hotel("Missing CSRF",0,false)))).andExpect(status().isForbidden());
    }

    @Test void catalogueOpensOnlyAfterReviewAndRejectsStaleOrUnsafeRetirement() throws Exception {
        var staff=login(STAFF);
        var draft=send(post("/api/v1/admin/hotels"),staff,hotel("Open safely",0,false),201);
        long h=id(draft);
        http.perform(get("/api/hotels/"+h)).andExpect(status().isNotFound());
        send(patch("/api/v1/admin/hotels/"+h),staff,hotel("Open safely",version(draft),true),409);
        var room=send(post("/api/v1/admin/hotels/"+h+"/rooms"),staff,room(version(draft),false),201);
        assertThat(room.path("active").asBoolean()).isFalse();
        var activeRoom=send(patch("/api/v1/admin/rooms/"+id(room)),staff,room(version(room),true),200);
        var before=adminHotel(staff,h);
        var active=send(patch("/api/v1/admin/hotels/"+h),staff,hotel("Open safely",version(before),true),200);
        assertThat(active.path("active").asBoolean()).isTrue();
        send(patch("/api/v1/admin/rooms/"+id(room)),staff,room(version(activeRoom),false),409);
        send(patch("/api/v1/admin/hotels/"+h),staff,hotel("Stale name",version(before),false),409);
        assertThat(countAudit("EDIT_HOTEL","HOTEL",h)).isOne();
        http.perform(get("/api/hotels/"+h)).andExpect(status().isOk());
    }

    @Test void stockBlocksAndReductionsCannotDisplaceAReservationAndClosureRetainsItsAccess() throws Exception {
        var staff=login(STAFF);
        var f=fixture(staff,"Inventory operations");
        var guest=open(null);
        var start=today().plusDays(12);
        var end=start.plusDays(2);
        var confirmed=reserve(guest,f.room,start,end,201);
        var offered=calendar(staff,f.room,start,end);
        assertThat(offered.path("nights").get(0).path("free").asInt()).isOne();
        long v=version(offered);
        send(post("/api/v1/admin/rooms/"+f.room+"/blocks"),staff,block(start,end,2,v),409);
        assertThat(countAudit("CREATE_BLOCK","ROOM",f.room)).isZero();
        var safe=send(post("/api/v1/admin/rooms/"+f.room+"/blocks"),staff,block(start,end,1,v),201);
        long blockId=safe.path("block").path("id").asLong();
        send(put("/api/v1/admin/rooms/"+f.room+"/capacity"),staff,Map.of("effectiveFrom",start,"units",1,
                "version",version(safe),"reason","Test an unsafe reduction"),409);
        assertThat(countAudit("SET_CAPACITY","ROOM",f.room)).isZero();
        reserve(open(null),f.room,start,end,409);
        var released=send(patch("/api/v1/admin/blocks/"+blockId),staff,Map.of("version",version(safe),"reason","Repair completed"),200);
        send(patch("/api/v1/admin/blocks/"+blockId),staff,Map.of("version",version(released),"reason","Duplicate action"),409);
        assertThat(calendar(staff,f.room,start,end).path("nights").get(0).path("free").asInt()).isOne();
        assertThat(countAudit("RELEASE_BLOCK","ROOM",f.room)).isOne();
        send(put("/api/v1/admin/rooms/"+f.room+"/capacity"),staff,Map.of("effectiveFrom",start.plusDays(1),"units",3,
                "version",version(released),"reason","Temporary rooms back in service"),200);
        var after=calendar(staff,f.room,start,end);
        assertThat(after.path("nights").get(0).path("capacity").asInt()).isEqualTo(2);
        assertThat(after.path("nights").get(1).path("capacity").asInt()).isEqualTo(3);
        send(patch("/api/v1/admin/hotels/"+f.hotel),staff,hotel("Inventory operations",version(adminHotel(staff,f.hotel)),false),200);
        http.perform(get("/api/hotels/"+f.hotel)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/bookings/"+confirmed.path("bookingReference").asText()).session(guest.session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hotelName").value("Inventory operations"));
    }

    @Test void verifiesPhotosAndNeverMakesAnInactiveOwnersPhotoPublic() throws Exception {
        var staff=login(STAFF);
        var draft=send(post("/api/v1/admin/hotels"),staff,hotel("Photo fixture",0,false),201);
        long h=id(draft);
        var wrong=new MockMultipartFile("file","fake.png","image/png","not a picture".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        upload(staff,h,version(draft),wrong).andExpect(status().isUnsupportedMediaType());
        assertThat(countAudit("ADD_CATALOG_IMAGE","HOTEL",h)).isZero();
        var image=new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB);
        byte[] actual;
        try(var bytes=new ByteArrayOutputStream()){
            ImageIO.write(image,"png",bytes);actual=bytes.toByteArray();
        }
        var good=new MockMultipartFile("file","fixture.png","image/png",actual);
        var saved=read(upload(staff,h,version(draft),good).andExpect(status().isCreated()).andReturn());
        http.perform(get(saved.path("url").asText())).andExpect(status().isNotFound());
        http.perform(get("/api/v1/admin/assets/"+saved.path("key").asText()).session(staff.session))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG));
        var cat=send(post("/api/v1/admin/hotels/"+h+"/rooms"),staff,room(version(saved),false),201);
        send(patch("/api/v1/admin/rooms/"+id(cat)),staff,room(version(cat),true),200);
        send(patch("/api/v1/admin/hotels/"+h),staff,hotel("Photo fixture",version(adminHotel(staff,h)),true),200);
        http.perform(get(saved.path("url").asText())).andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG));
        http.perform(get("/api/hotels/"+h)).andExpect(status().isOk()).andExpect(jsonPath("$.imageUrls[0]").value(saved.path("url").asText()));
    }

    @Test void editingAFreshLegacyDemoPropertyPreservesAmenitiesAndPhotos() throws Exception {
        var staff=login(STAFF);
        String original="https://example.test/assets/illustration.png";
        jdbc.update("""
            INSERT INTO hotel(name,location,description,amenities,rating,image_urls,check_in_time,check_out_time,cancellation_policy,city,region,property_type,active)
            VALUES ('Legacy catalog fixture','Mumbai, Maharashtra','Original demo','["Original garden"]',4.5,?,
                    '14:00:00','11:00:00','Original policy','Mumbai','Maharashtra','Demo hotel',TRUE)
            """,json.writeValueAsString(List.of(original)));
        long h=Objects.requireNonNull(jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name='Legacy catalog fixture'",Long.class));
        jdbc.update("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms)
            VALUES (?,'Legacy fixture room','One room',2000,2,1)
            """,h);
        var old=adminHotel(staff,h);
        assertThat(old.path("amenities").get(0).asText()).isEqualTo("Original garden");
        var input=new HashMap<>(hotel("Legacy catalog fixture",version(old),true));
        input.put("amenities",List.of(old.path("amenities").get(0).asText()));
        var next=send(patch("/api/v1/admin/hotels/"+h),staff,input,200);
        byte[] image;
        try(var bytes=new ByteArrayOutputStream()){
            ImageIO.write(new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",bytes);
            image=bytes.toByteArray();
        }
        upload(staff,h,version(next),new MockMultipartFile("file","photo.png","image/png",image)).andExpect(status().isCreated());
        http.perform(get("/api/hotels/"+h)).andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrls.length()").value(2))
                .andExpect(jsonPath("$.imageUrls[1]").value(original))
                .andExpect(jsonPath("$.amenities[0]").value("Original garden"));
    }

    @Test void accountStatusRevokesOldSessionsEvenAfterReactivationAndAuditIsCursorStable() throws Exception {
        var staff=login(STAFF);
        var customer=register("phase3-disabled@example.test");
        long customerId=read(http.perform(get("/api/v1/me").session(customer.session)).andExpect(status().isOk()).andReturn())
                .path("id").asLong();
        var disabled=send(patch("/api/v1/admin/users/"+customerId),staff,
                Map.of("state","DISABLED","version",0,"reason","Synthetic status test"),200);
        http.perform(get("/api/v1/me").session(customer.session)).andExpect(status().isUnauthorized());
        send(patch("/api/v1/admin/users/"+customerId),staff,
                Map.of("state","ACTIVE","version",version(disabled),"reason","Synthetic re-enable test"),200);
        http.perform(get("/api/v1/me").session(customer.session)).andExpect(status().isUnauthorized());
        var newSession=login("phase3-disabled@example.test");
        http.perform(get("/api/v1/me").session(newSession.session)).andExpect(status().isOk());
        var request=get("/api/v1/admin/audit").session(staff.session).param("from",today().minusDays(2).toString())
                .param("to",today().plusDays(2).toString()).param("resource","USER").param("size","1");
        var first=read(http.perform(request).andExpect(status().isOk()).andReturn());
        var next=read(http.perform(request.param("before",first.path("nextBefore").asText())).andExpect(status().isOk()).andReturn());
        assertThat(first.path("items").get(0).path("id")).isNotEqualTo(next.path("items").get(0).path("id"));
        assertThat(first.toString()).doesNotContain("phase3-disabled@example.test",PASS);
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_FRESH_URL",matches=".+")
    void realMysqlSerializesTheLastBookingAgainstAMaintenanceBlock() throws Exception {
        var staff=login(STAFF);
        var guest=open(null);
        var f=fixture(staff,"Inventory race");
        var day=today().plusDays(28);
        var end=day.plusDays(1);
        var current=calendar(staff,f.room,day,end);
        send(put("/api/v1/admin/rooms/"+f.room+"/capacity"),staff,
                Map.of("effectiveFrom",day,"units",1,"version",version(current),"reason","One room remains"),200);
        long v=version(calendar(staff,f.room,day,end));
        ExecutorService threads=Executors.newFixedThreadPool(2);
        try{
            CountDownLatch go=new CountDownLatch(1);
            var booking=threads.submit(()->{go.await();return http.perform(bookingRequest(guest,f.room,day,end)).andReturn().getResponse().getStatus();});
            var block=threads.submit(()->{go.await();return http.perform(write(post("/api/v1/admin/rooms/"+f.room+"/blocks"),staff,block(day,end,1,v))).andReturn().getResponse().getStatus();});
            go.countDown();
            assertThat(List.of(booking.get(15,TimeUnit.SECONDS),block.get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201,409);
            assertThat(calendar(staff,f.room,day,end).path("nights").get(0).path("free").asInt()).isZero();
        } finally {threads.shutdownNow();}
    }

    private Fixture fixture(Browser staff,String name)throws Exception{
        var h=send(post("/api/v1/admin/hotels"),staff,hotel(name,0,false),201);
        var r=send(post("/api/v1/admin/hotels/"+id(h)+"/rooms"),staff,room(version(h),false),201);
        send(patch("/api/v1/admin/rooms/"+id(r)),staff,room(version(r),true),200);
        send(patch("/api/v1/admin/hotels/"+id(h)),staff,hotel(name,version(adminHotel(staff,id(h))),true),200);
        return new Fixture(id(h),id(r));
    }
    private JsonNode adminHotel(Browser staff,long hotel)throws Exception{
        return read(http.perform(get("/api/v1/admin/hotels/"+hotel).session(staff.session)).andExpect(status().isOk()).andReturn());
    }
    private JsonNode calendar(Browser staff,long room,LocalDate from,LocalDate to)throws Exception{
        return read(http.perform(get("/api/v1/admin/rooms/"+room+"/calendar").session(staff.session)
                .param("from",from.toString()).param("to",to.toString())).andExpect(status().isOk()).andReturn());
    }
    private Browser register(String email)throws Exception{
        var guest=open(null);
        send(post("/api/v1/auth/register"),guest,Map.of("name","Fixture customer","email",email,"password",PASS,
                "role","PLATFORM_ADMIN"),201);
        return login(email);
    }
    private Browser login(String email)throws Exception{
        var anonymous=open(null);
        var result=http.perform(write(post("/api/v1/auth/login"),anonymous,Map.of("email",email,"password",PASS)))
                .andExpect(status().isOk()).andReturn();
        return open((MockHttpSession)result.getRequest().getSession(false));
    }
    private Browser open(MockHttpSession session)throws Exception{
        var request=get("/api/v1/session");
        if(session!=null)request.session(session);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText());
    }
    private JsonNode reserve(Browser browser,long room,LocalDate from,LocalDate to,int status)throws Exception{
        return read(http.perform(bookingRequest(browser,room,from,to)).andExpect(status().is(status)).andReturn());
    }
    private MockHttpServletRequestBuilder bookingRequest(Browser session,long room,LocalDate from,LocalDate to)throws Exception{
        var data=Map.<String,Object>of("roomTypeId",room,"checkIn",from,"checkOut",to,
                "customerName","Synthetic traveller","email","stock-test@example.test","phone","9876500033","partySize",1);
        var reviewed=com.transitandtile.pricing.QuoteTestSupport.reviewed(http,json,session.session,session.csrf,data);
        return write(post("/api/v1/bookings"),session,reviewed).header("Idempotency-Key",UUID.randomUUID().toString());
    }
    private ResultActions upload(Browser staff,long hotel,long version,MockMultipartFile file)throws Exception{
        return http.perform(multipart("/api/v1/admin/assets").file(file).session(staff.session).header("X-CSRF-TOKEN",staff.csrf)
                .param("hotelId",Long.toString(hotel)).param("version",Long.toString(version))
                .param("alt","Illustrative fixture").param("reason","Fixture photo").param("position","0"));
    }
    private JsonNode send(MockHttpServletRequestBuilder request,Browser session,Object data,int want)throws Exception{
        return read(http.perform(write(request,session,data)).andExpect(status().is(want)).andReturn());
    }
    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser session,Object data)throws Exception{
        return request.session(session.session).header("X-CSRF-TOKEN",session.csrf).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(data));
    }
    private JsonNode read(MvcResult result)throws Exception{return json.readTree(result.getResponse().getContentAsByteArray());}
    private long countAudit(String event,String resource,long id){
        return Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action=? AND resource=? AND resource_key=?",
                Long.class,event,resource,Long.toString(id)));
    }
    private static long id(JsonNode result){return result.path("id").asLong();}
    private static long version(JsonNode result){return result.path("version").asLong();}
    private static LocalDate today(){return LocalDate.now(ZoneId.of("Asia/Kolkata"));}
    private static Map<String,Object> hotel(String name,long version,boolean active){
        return Map.ofEntries(Map.entry("name",name),Map.entry("city","Mumbai"),Map.entry("region","Maharashtra"),
                Map.entry("address","Synthetic fixture address"),Map.entry("description","Demo property"),
                Map.entry("propertyType","Demo hotel"),Map.entry("timeZone","Asia/Kolkata"),Map.entry("checkIn","14:00"),
                Map.entry("checkOut","11:00"),Map.entry("amenities",List.of("Wi-Fi")),Map.entry("reason","Catalogue review"),
                Map.entry("version",version),Map.entry("active",active));
    }
    private static Map<String,Object> room(long version,boolean active){
        return Map.of("name","Suite","description","Demo suite","bed","One king bed","guestCapacity",2,"initialUnits",2,
                "nightlyPrice",6500,"amenities",List.of("Desk"),"reason","Category review","version",version,"active",active);
    }
    private static Map<String,Object> block(LocalDate from,LocalDate to,int units,long version){
        return Map.of("from",from,"to",to,"units",units,"version",version,"reason","Local maintenance fixture");
    }
}
