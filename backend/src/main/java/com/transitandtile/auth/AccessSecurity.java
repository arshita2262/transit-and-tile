package com.transitandtile.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
class AccessSecurity {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    HttpSessionSecurityContextRepository repository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfRepository() {
        var repository = new HttpSessionCsrfTokenRepository();
        repository.setHeaderName("X-CSRF-TOKEN");
        return repository;
    }

    @Bean
    SecurityFilterChain phaseOneFilter(HttpSecurity http, ObjectMapper json,
            HttpSessionSecurityContextRepository context, HttpSessionCsrfTokenRepository csrf)
            throws Exception {
        return http
                .securityContext(security -> security.securityContextRepository(context).requireExplicitSave(true))
                .csrf(config -> config.csrfTokenRepository(csrf)
                        .ignoringRequestMatchers("/api/bookings", "/api/bookings/**"))
                .logout(config -> config.disable())
                .requestCache(config -> config.disable())
                .headers(headers -> headers.contentSecurityPolicy(csp ->
                        csp.policyDirectives("frame-ancestors 'none'; object-src 'none'; base-uri 'self'")))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET,"/internal/live","/internal/ready","/internal/metrics","/internal/api-reference").permitAll()
                        .requestMatchers("/api/bookings", "/api/bookings/**").denyAll()
                        .requestMatchers("/api/v1/admin/**").hasRole("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/hotels", "/api/hotels/**", "/api/v1/hotels/**", "/api/v1/hotel-search", "/api/v1/rooms/**", "/api/v1/catalog-media/**", "/api/v1/session", "/api/v1/sandbox-payments/mode").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/logout", "/api/v1/guest/challenges", "/api/v1/guest/verify",
                                "/api/v1/bookings", "/api/v1/quotes").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/bookings/*", "/api/v1/bookings/*/confirmation-document",
                                "/api/v1/bookings/*/sandbox-payment", "/api/v1/bookings/*/sandbox-invoice").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/bookings/*/cancel", "/api/v1/bookings/*/sandbox-payment/order",
                                "/api/v1/bookings/*/sandbox-payment/verify", "/api/v1/bookings/*/sandbox-payment/release",
                                "/api/v1/bookings/*/sandbox-payment/simulate").permitAll()
                        .requestMatchers("/api/v1/me", "/api/v1/me/**").hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> denied(req.getServletPath(), req.getRequestURI(), res,
                                json, 401, "SIGN_IN_REQUIRED", "Sign in to continue."))
                        .accessDeniedHandler((req, res, ex) -> denied(req.getServletPath(), req.getRequestURI(), res,
                                json, 403, "ACCESS_DENIED", "That action isn’t allowed. Reload if your session has expired.")))
                .build();
    }

    private static void denied(String servletPath, String uri, HttpServletResponse res, ObjectMapper json,
            int status, String code, String message) throws IOException {
        String path = servletPath.isBlank() ? uri : servletPath;
        if (path.equals("/api/bookings") || path.startsWith("/api/bookings/")) {
            status = 410;
            code = "BOOKING_API_RETIRED";
            message = "Use the verified booking flow in the updated app.";
        }
        res.setStatus(status);
        res.setContentType("application/json");
        res.setHeader("Cache-Control", "no-store");
        json.writeValue(res.getOutputStream(), Map.of("status", status, "code", code, "message", message));
    }
}
