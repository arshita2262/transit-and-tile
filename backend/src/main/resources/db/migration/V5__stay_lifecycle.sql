CREATE TABLE cancellation_policy_version (
    policy_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    policy_name VARCHAR(100) NOT NULL,
    policy_kind VARCHAR(24) NOT NULL,
    notice_hours INT,
    published_by BIGINT,
    published_at DATETIME(6),
    supersedes_id BIGINT,
    CONSTRAINT fk_policy_actor FOREIGN KEY (published_by) REFERENCES users(user_id),
    CONSTRAINT fk_policy_previous FOREIGN KEY (supersedes_id) REFERENCES cancellation_policy_version(policy_id),
    CONSTRAINT chk_stay_policy_rule CHECK (
        (policy_kind = 'FREE_UNTIL' AND notice_hours IS NOT NULL AND notice_hours BETWEEN 1 AND 720)
        OR (policy_kind = 'NO_CANCELLATION' AND notice_hours IS NULL))
);

INSERT INTO cancellation_policy_version (policy_id, policy_name, policy_kind, notice_hours)
VALUES (1, 'Standard free cancellation', 'FREE_UNTIL', 24);

ALTER TABLE room_type ADD COLUMN cancellation_policy_id BIGINT NOT NULL DEFAULT 1;
ALTER TABLE room_type ADD CONSTRAINT fk_room_cancel_policy FOREIGN KEY (cancellation_policy_id)
    REFERENCES cancellation_policy_version(policy_id);

ALTER TABLE booking ADD COLUMN cancellation_policy_id BIGINT NOT NULL DEFAULT 1;
ALTER TABLE booking ADD CONSTRAINT fk_booked_cancel_policy FOREIGN KEY (cancellation_policy_id)
    REFERENCES cancellation_policy_version(policy_id);
ALTER TABLE booking ADD COLUMN event_version INT NOT NULL DEFAULT 0;
ALTER TABLE booking ADD COLUMN inventory_end DATE;
ALTER TABLE booking ADD COLUMN arrived_at DATETIME(6);
ALTER TABLE booking ADD COLUMN departed_at DATETIME(6);
ALTER TABLE booking ADD COLUMN cancelled_at DATETIME(6);
ALTER TABLE booking ADD COLUMN cancellation_reason VARCHAR(40);
ALTER TABLE booking ADD COLUMN cancellation_fee DECIMAL(10,2);

CREATE TABLE booking_status_history (
    history_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_id BIGINT NOT NULL,
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    event_version INT NOT NULL,
    event_key VARCHAR(80) NOT NULL,
    request_digest VARCHAR(64),
    actor_kind VARCHAR(24) NOT NULL,
    actor_id BIGINT,
    event_at DATETIME(6),
    reason VARCHAR(300),
    inventory_end DATE,
    CONSTRAINT fk_stay_event_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
    CONSTRAINT fk_stay_event_actor FOREIGN KEY (actor_id) REFERENCES users(user_id),
    CONSTRAINT uk_stay_event_version UNIQUE (booking_id, event_version),
    CONSTRAINT uk_stay_event_key UNIQUE (booking_id, event_key)
);
INSERT INTO booking_status_history (booking_id, to_status, event_version, event_key, actor_kind)
SELECT booking_id, status, 0, 'baseline', 'IMPORTED' FROM booking;

CREATE INDEX idx_stay_arrivals ON booking (check_in, status, booking_id);
CREATE INDEX idx_stay_departures ON booking (check_out, status, booking_id);

-- Durable event intent only. No sender is enabled by this phase.
CREATE TABLE stay_notification_intent (
    booking_id BIGINT NOT NULL,
    event_version INT NOT NULL,
    notification_type VARCHAR(20) NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    PRIMARY KEY (booking_id, event_version),
    CONSTRAINT fk_stay_notification_event FOREIGN KEY (booking_id, event_version)
        REFERENCES booking_status_history(booking_id, event_version)
);
