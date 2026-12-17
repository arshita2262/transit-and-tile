package com.transitandtile.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Only the same-namespace TLS edge can set this header: the app is bound to loopback. */
@Component
class StaffSecondFactor {
    private final boolean enforced;
    private final String pins;
    StaffSecondFactor(Environment env,@Value("${transit.ops.staff-pins:}") String pins){
        this.enforced=env.acceptsProfiles(Profiles.of("prod","rehearsal"));this.pins=pins;
    }
    boolean accepts(long staffId,HttpServletRequest req){
        if(!enforced)return true;
        if(!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(req.getRemoteAddr()))return false;
        String pem=req.getHeader("X-Verified-Staff-Certificate");
        if(pem==null || pem.length()>16384 || pins.isBlank())return false;
        try{
            byte[] bytes=URLDecoder.decode(pem,StandardCharsets.UTF_8).getBytes(StandardCharsets.US_ASCII);
            var cert=(X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(bytes));
            cert.checkValidity();
            var actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
            var allowed=new Properties(); try(var r=Files.newBufferedReader(Path.of(pins))){allowed.load(r);}
            return Arrays.stream(allowed.getProperty(Long.toString(staffId),"").split(",")).map(String::strip).anyMatch(actual::equalsIgnoreCase);
        }catch(Exception invalid){return false;}
    }
    void require(long id,HttpServletRequest req){
        if(!accepts(id,req))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A staff sign-in factor is required.");
    }
}
