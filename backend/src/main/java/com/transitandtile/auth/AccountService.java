package com.transitandtile.auth;

import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AccountService {
    record Register(@NotBlank @Size(max=120) String name, @NotBlank @Email @Size(max=254) String email,
                    @NotBlank @Size(max=72) String password,
                    @Size(max=25) @Pattern(regexp="^[+0-9(). -]*$") String phone) {}
    record Login(@NotBlank @Email @Size(max=254) String email, @NotBlank @Size(max=72) String password) {}
    record Edit(@NotBlank @Size(max=120) String name,
                @Size(max=25) @Pattern(regexp="^[+0-9(). -]*$") String phone, long version,
                Boolean stayEmailUpdates, Boolean preArrivalReminders) {}
    record Self(Long id, String name, String email, String phone, String role, long version,
                boolean stayEmailUpdates, boolean preArrivalReminders,
                @com.fasterxml.jackson.annotation.JsonIgnore long sessionEpoch) {}
    record Actor(Long id, String role, long sessionEpoch) implements java.io.Serializable {}
    private static final Set<String> BLOCKED_PASSWORDS = Set.of(
        "passwordpassword", "password12345678", "123456789012345", "1234567890123456",
        "qwertyuiopasdfgh", "letmeinletmeinletmein", "adminadminadmin", "transitandtile123");
    private final AccountRepository accounts;
    private final PasswordEncoder passwordEncoder;
    private final String dummyHash;
    private final com.transitandtile.notification.NotificationEvents notifications;

    AccountService(AccountRepository accounts, PasswordEncoder passwordEncoder, com.transitandtile.notification.NotificationEvents notifications) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.notifications = notifications;
        this.dummyHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
    }

    @Transactional
    Self register(Register request) {
        String email = normalize(request.email());
        String password = request.password();
        if (password.codePointCount(0, password.length()) < 15
                || password.getBytes(StandardCharsets.UTF_8).length > 72
                || BLOCKED_PASSWORDS.contains(password.toLowerCase(Locale.ROOT))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose a less common password with at least 15 characters and at most 72 UTF-8 bytes.");
        }
        var account = new UserAccount();
        account.name = request.name().strip();
        account.email = email;
        account.phone = phone(request.phone());
        account.passwordHash = passwordEncoder.encode(password);
        try {
            account=accounts.saveAndFlush(account);
            notifications.registered(account.id,account.email);
            return map(account);
        } catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This account could not be created.");
        }
    }

    @Transactional(readOnly=true)
    Self login(Login request) {
        String value = request.password();
        if (value.getBytes(StandardCharsets.UTF_8).length > 72) rejectLogin();
        var account = accounts.findByEmail(normalize(request.email())).orElse(null);
        boolean accepted = passwordEncoder.matches(value, account == null ? dummyHash : account.passwordHash);
        if (!accepted || account == null || account.state != UserAccount.State.ACTIVE) rejectLogin();
        return map(account);
    }

    @Transactional(readOnly=true)
    Self get(Actor actor) {
        return map(active(actor));
    }

    @Transactional
    Self edit(Actor actor, Edit request) {
        var account = active(actor);
        if (account.version != request.version()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Profile changed. Reload and try again.");
        }
        account.name = request.name().strip();
        account.phone = phone(request.phone());
        if(request.stayEmailUpdates()!=null)account.stayEmailUpdates=request.stayEmailUpdates();
        if(request.preArrivalReminders()!=null)account.preArrivalReminders=request.preArrivalReminders();
        return map(accounts.saveAndFlush(account));
    }

    private UserAccount active(Actor actor) {
        var account = accounts.findById(actor.id()).orElseThrow(AccountService::signIn);
        if (account.state != UserAccount.State.ACTIVE || !account.role.name().equals(actor.role())
                || account.sessionEpoch != actor.sessionEpoch()) throw signIn();
        return account;
    }

    static ResponseStatusException signIn() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to continue.");
    }

    static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static String phone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String trimmed = phone.strip();
        int digits = trimmed.replaceAll("[^0-9]", "").length();
        if (digits < 7 || digits > 15 || (trimmed.contains("+") && !trimmed.matches("^\\+[^+]+$"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid phone number.");
        }
        return trimmed;
    }

    private static void rejectLogin() {
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email or password is incorrect.");
    }

    private static Self map(UserAccount account) {
        return new Self(account.id, account.name, account.email, account.phone, account.role.name(), account.version, account.stayEmailUpdates, account.preArrivalReminders, account.sessionEpoch);
    }
}
