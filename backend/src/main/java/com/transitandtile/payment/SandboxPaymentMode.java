package com.transitandtile.payment;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** No provider, account or credentials are available outside the loopback development profile. */
@Component
public class SandboxPaymentMode {
    public static final Duration HOLD = Duration.ofMinutes(10);
    private final boolean sandbox;
    private final boolean newCheckout;

    public SandboxPaymentMode(Environment environment,javax.sql.DataSource dataSource,
            @Value("${transit.payments.sandbox-enabled:false}") boolean sandbox,
            @Value("${transit.payments.new-checkout:true}") boolean newCheckout) {
        if(sandbox && !safeRuntime(environment,dataSource))
            throw new IllegalStateException("Sandbox payments require the loopback local profile and a dedicated disposable database.");
        this.sandbox = sandbox;
        this.newCheckout = newCheckout;
    }

    private static boolean safeRuntime(Environment environment,javax.sql.DataSource source){
        // Phase 9 staging accepts only a separately named disposable database, never a live provider.
        if(java.util.Arrays.equals(environment.getActiveProfiles(),new String[]{"rehearsal"})
                && "127.0.0.1".equals(environment.getProperty("server.address"))
                && source instanceof com.zaxxer.hikari.HikariDataSource fixture){
            var url=fixture.getJdbcUrl();
            return "jdbc:h2:mem:phase9_rehearsal;MODE=MySQL;DB_CLOSE_DELAY=-1".equals(url)
                || "jdbc:mysql://db:3306/transit_rehearsal?sslMode=REQUIRED&connectTimeout=2500&socketTimeout=10000&serverTimezone=UTC".equals(url);
        }
        if(!environment.acceptsProfiles(Profiles.of("local"))
                ||java.util.Arrays.stream(environment.getActiveProfiles()).anyMatch(p->!p.equals("local")&&!p.equals("ci"))
                ||!"127.0.0.1".equals(environment.getProperty("server.address")))return false;
        if(!(source instanceof com.zaxxer.hikari.HikariDataSource pool))return false;
        String url=pool.getJdbcUrl();
        if(url==null)return false;
        return url.matches("jdbc:h2:mem:phase8_[a-z0-9_]+;MODE=MySQL;DB_CLOSE_DELAY=-1")
                || url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_payment_(demo|test_db)(?:\\?(?:sslMode=DISABLED|allowPublicKeyRetrieval=true|serverTimezone=Asia/Kolkata)(?:&(?:sslMode=DISABLED|allowPublicKeyRetrieval=true|serverTimezone=Asia/Kolkata))*)?");
    }

    public boolean sandbox() { return sandbox; }
    public boolean startNewHold() { return sandbox && newCheckout; }
    public void require() {
        if (!sandbox) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Local sandbox payments are disabled.");
    }
}
