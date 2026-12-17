package com.transitandtile.auth;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@Profile("local")
class LocalAdminProvisioner {
    @Bean
    ApplicationRunner provisionLocalStaff(AccountRepository accounts,PasswordEncoder encoder,
            @Value("${TT_DEMO_ADMIN_EMAIL:}") String login,@Value("${TT_DEMO_ADMIN_PASSWORD:}") String password) {
        return args -> {
            if(login.isBlank()&&password.isBlank()) return;
            String email=AccountService.normalize(login);
            if(!email.matches("[^\\s@]+@[^\\s@]+\\.test") || email.length()>254
                    || password.codePointCount(0,password.length())<15 || password.getBytes(StandardCharsets.UTF_8).length>72)
                throw new IllegalArgumentException("For local staff, set a fictional .test email and a unique 15–72-byte password.");
            var existing=accounts.findByEmail(email);
            if(existing.isPresent()){
                if(existing.get().role!=UserAccount.Role.PLATFORM_ADMIN)
                    throw new IllegalStateException("The local staff login is already assigned to a customer. No role was changed.");
                return;
            }
            var staff=new UserAccount();
            staff.name="Local demo administrator";
            staff.email=email;
            staff.passwordHash=encoder.encode(password);
            staff.role=UserAccount.Role.PLATFORM_ADMIN;
            accounts.saveAndFlush(staff);
        };
    }
}
