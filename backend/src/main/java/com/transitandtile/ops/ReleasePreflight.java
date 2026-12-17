package com.transitandtile.ops;

import java.nio.file.*;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.*;
import org.springframework.core.env.*;

/** Runs after configuration resolution and before Flyway, any servlet or local fixtures. */
public class ReleasePreflight implements EnvironmentPostProcessor,Ordered {
    @Override public int getOrder(){return Ordered.LOWEST_PRECEDENCE;}
    @Override public void postProcessEnvironment(ConfigurableEnvironment e,SpringApplication app){
        var profiles=Set.of(e.getActiveProfiles());
        if(!profiles.contains("prod")&&!profiles.contains("rehearsal"))return;
        require(profiles.size()==1,"Choose exactly one release profile");
        require("127.0.0.1".equals(e.getProperty("server.address")),"The API must bind to IPv4 loopback");
        require("none".equalsIgnoreCase(e.getProperty("server.forward-headers-strategy")),"Forwarded identity is not trusted");
        require(e.getProperty("server.servlet.session.cookie.secure",Boolean.class,false),"Secure cookies are required");
        require(!e.getProperty("transit.mail-enabled",Boolean.class,false),"External mail is not part of this approved release");
        require(e.getProperty("transit.ops.token","").strip().length()>=32,"Set a strong independent operations token");
        var pins=e.getProperty("transit.ops.staff-pins","");
        require(!pins.isBlank() && Files.isRegularFile(Path.of(pins)),"Mount the per-account staff certificate pins");
        if(profiles.contains("prod")){
            require(!e.getProperty("transit.payments.sandbox-enabled",Boolean.class,false),"Disable public simulated checkout");
            require(!e.getProperty("transit.notify-loopback-enabled",Boolean.class,false),"Disable the test notification sink");
            var url=e.getProperty("spring.datasource.url","");
            var parts=url.split("\\?",2);
            require(parts.length==2 && Arrays.stream(parts[1].split("&")).filter(s->s.toLowerCase(Locale.ROOT).startsWith("sslmode=")).toList().equals(List.of("sslMode=VERIFY_IDENTITY")),"Verified database TLS is required");
            require(!e.getProperty("spring.datasource.username","").equals(e.getProperty("spring.flyway.user","")),"Separate runtime and migration accounts are required");
        }
    }
    private static void require(boolean test,String message){if(!test)throw new IllegalStateException(message);}
}
