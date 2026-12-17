package com.transitandtile.release;

import com.transitandtile.TransitAndTileApplication;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.*;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Explicit test-only launcher. Cannot run against customer data or be packaged in the runtime JAR. */
public class PhaseNineRehearsal {
    public static void main(String[] args){SpringApplication.run(new Class<?>[]{TransitAndTileApplication.class,Fixtures.class},args);}
    @TestConfiguration
    static class Fixtures {
        @Bean ApplicationRunner fixture(DataSource ds,JdbcTemplate j,PasswordEncoder encoder){
            return args->{
                try(var c=ds.getConnection()){
                    String url=c.getMetaData().getURL();
                    if(!url.equals("jdbc:h2:mem:phase9_rehearsal"))throw new IllegalStateException("Fixture launcher only permits its named in-memory H2 database.");
                }
                new ResourceDatabasePopulator(new ClassPathResource("data.sql"), new ClassPathResource("data-phase2.sql")).execute(ds);
                int original=j.queryForObject("SELECT COUNT(*) FROM hotel",Integer.class);
                int categories=j.queryForObject("SELECT COUNT(*) FROM room_type",Integer.class);
                for(int n=original+1;n<=500;n++)j.update("INSERT INTO hotel(hotel_id,name,location,city,description,rating,amenities,image_urls,check_in_time,check_out_time,cancellation_policy) VALUES(?,?,?,?,?,4.0,'[]','[]','14:00:00','11:00:00','Standard')",
                    1000+n,"Fixture Lodge "+n,"Zone "+(n%24),"Zone "+(n%24),"Synthetic release fixture");
                j.batchUpdate("INSERT INTO room_type(room_type_id,hotel_id,room_name,description,price_per_night,capacity,total_rooms) VALUES(?,?,?,?,1000,3,60)",
                    java.util.stream.IntStream.rangeClosed(1,2000-categories).mapToObj(n->new Object[]{5000+n,1000+original+1+(n-1)%(500-original),"Fixture "+n,"Demo"}).toList());
                for(int batch=0;batch<100;batch++){
                    var rows=new ArrayList<Object[]>();
                    for(int k=0;k<1000;k++){int n=batch*1000+k, room=5001+n%(2000-categories);
                        LocalDate day=LocalDate.now().plusDays(n%5==0?10+n%9:-300+n%240);
                        rows.add(new Object[]{room,"FIX-"+n,java.sql.Date.valueOf(day),java.sql.Date.valueOf(day.plusDays(2))});
                    }
                    j.batchUpdate("INSERT INTO booking(room_type_id,booking_reference,customer_name,email,phone,check_in,check_out,price_per_night_at_booking,total_amount,status,guest_count) VALUES(?,?,'Fixture Traveller','fixture@example.test','0000000000',?,?,1000,2000,'CONFIRMED',1)",rows);
                }
                String pass=System.getenv("TT_FIXTURE_STAFF_PASSWORD");
                if(pass!=null)j.update("INSERT INTO users(user_id,email_key,display_name,password_hash,role,state,version) VALUES(900001,'staff@example.test','Rehearsal staff',?,'PLATFORM_ADMIN','ACTIVE',0)",encoder.encode(pass));
                System.out.println("PHASE9_FIXTURE_READY hotels="+j.queryForObject("SELECT COUNT(*) FROM hotel",Integer.class)+" categories="+j.queryForObject("SELECT COUNT(*) FROM room_type",Integer.class)+" bookings="+j.queryForObject("SELECT COUNT(*) FROM booking",Integer.class));
            };
        }
    }
}
