package com.transitandtile.auth;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class UserAccount {
    public enum Role { CUSTOMER, PLATFORM_ADMIN }
    public enum State { ACTIVE, DISABLED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    Long id;
    @Column(name = "email_key", nullable = false, length = 254, unique = true)
    String email;
    @Column(name = "display_name", nullable = false, length = 120)
    String name;
    @Column(length = 25)
    String phone;
    @Column(name = "password_hash", nullable = false, length = 255)
    String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    Role role = Role.CUSTOMER;
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    State state = State.ACTIVE;
    @Column(name = "session_epoch", nullable = false)
    @org.hibernate.annotations.ColumnDefault("0")
    long sessionEpoch;
    @Column(name = "stay_email_updates", nullable = false)
    boolean stayEmailUpdates = true;
    @Column(name = "pre_arrival_reminders", nullable = false)
    boolean preArrivalReminders;
    @Version
    long version;
}
