package com.transitandtile.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** The test issuer and verifier share one process-local key. No real credential, key file or outbound route exists. */
@Component
class SandboxSignatures {
    private final byte[] key = new byte[32];
    private final Clock clock;
    record Envelope(long timestamp, byte[] raw, String signature) {}

    SandboxSignatures(Clock clock) {
        this.clock=clock;
        new SecureRandom().nextBytes(key);
    }
    Envelope sign(byte[] bytes) {
        long timestamp=clock.instant().getEpochSecond();
        return new Envelope(timestamp, bytes.clone(), HexFormat.of().formatHex(mac(timestamp,bytes)));
    }
    boolean authentic(Envelope e) {
        if(e==null||e.raw()==null||e.raw().length==0||e.raw().length>2048
                ||e.signature()==null||!e.signature().matches("[0-9a-f]{64}"))return false;
        long now=clock.instant().getEpochSecond();
        if(e.timestamp()<now-300||e.timestamp()>now+30)return false;
        return MessageDigest.isEqual(mac(e.timestamp(),e.raw()),HexFormat.of().parseHex(e.signature()));
    }
    private byte[] mac(long timestamp,byte[] raw) {
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key,"HmacSHA256"));
            mac.update((timestamp+".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(raw);
        }catch(java.security.GeneralSecurityException unexpected){
            throw new IllegalStateException("Local test signing unavailable.",unexpected);
        }
    }
    static String evidence(byte[] raw){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
