package com.transitandtile.payment;

import static org.assertj.core.api.Assertions.*;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SandboxPaymentModeTest {
    @Test void defaultsDisabledAndOnlyTheActualLoopbackFixtureCanEnable(){
        var env=new MockEnvironment().withProperty("server.address","127.0.0.1");
        env.setActiveProfiles("local");
        try(var source=new HikariDataSource()){
            source.setJdbcUrl("jdbc:h2:mem:phase8_runner;MODE=MySQL;DB_CLOSE_DELAY=-1");
            assertThat(new SandboxPaymentMode(env,source,false,true).sandbox()).isFalse();
            var rollback=new SandboxPaymentMode(env,source,true,false);
            assertThat(rollback.sandbox()).isTrue();
            assertThat(rollback.startNewHold()).isFalse();
            env.setActiveProfiles("local","prod");
            assertThatThrownBy(()->new SandboxPaymentMode(env,source,true,true)).isInstanceOf(IllegalStateException.class);
            env.setActiveProfiles("local");
            env.setProperty("server.address","0.0.0.0");
            assertThatThrownBy(()->new SandboxPaymentMode(env,source,true,true)).isInstanceOf(IllegalStateException.class);
            env.setProperty("server.address","127.0.0.1");
            source.setJdbcUrl("jdbc:mysql://127.0.0.1:3306/transit_and_tile_db");
            assertThatThrownBy(()->new SandboxPaymentMode(env,source,true,true)).isInstanceOf(IllegalStateException.class);
            source.setJdbcUrl("jdbc:mysql://example.test:3306/transit_and_tile_payment_demo");
            assertThatThrownBy(()->new SandboxPaymentMode(env,source,true,true)).isInstanceOf(IllegalStateException.class);
            source.setJdbcUrl("jdbc:mysql://127.0.0.1:3306/transit_and_tile_payment_demo?sslMode=DISABLED&serverTimezone=Asia/Kolkata&allowPublicKeyRetrieval=true");
            assertThat(new SandboxPaymentMode(env,source,true,true).startNewHold()).isTrue();
        }
    }
}
