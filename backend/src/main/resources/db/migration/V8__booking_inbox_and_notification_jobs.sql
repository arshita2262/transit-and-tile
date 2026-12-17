ALTER TABLE users ADD COLUMN stay_email_updates BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN pre_arrival_reminders BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE booking_notice (
    notice_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_key VARCHAR(96) NOT NULL,
    recipient_user_id BIGINT NOT NULL,
    booking_id BIGINT,
    notice_kind VARCHAR(24) NOT NULL,
    notice_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    CONSTRAINT uk_notice_recipient_event UNIQUE (recipient_user_id,event_key),
    CONSTRAINT fk_notice_user FOREIGN KEY (recipient_user_id) REFERENCES users(user_id),
    CONSTRAINT fk_notice_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);
CREATE INDEX idx_notice_recent ON booking_notice(recipient_user_id,notice_id);

CREATE TABLE notification_job (
    job_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_key VARCHAR(96) NOT NULL,
    delivery_channel VARCHAR(12) NOT NULL,
    notice_kind VARCHAR(24) NOT NULL,
    recipient_user_id BIGINT,
    booking_id BIGINT,
    scheduled_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    delivery_state VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
    lease_token VARCHAR(36),
    leased_until DATETIME(6),
    dispatch_started BOOLEAN NOT NULL DEFAULT FALSE,
    last_result VARCHAR(40),
    provider_reference VARCHAR(100),
    CONSTRAINT uk_notification_event_channel UNIQUE(event_key,delivery_channel),
    CONSTRAINT fk_notice_job_user FOREIGN KEY (recipient_user_id) REFERENCES users(user_id),
    CONSTRAINT fk_notice_job_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);
CREATE INDEX idx_notice_job_due ON notification_job(delivery_state,next_attempt_at,job_id);
CREATE INDEX idx_notice_job_lease ON notification_job(delivery_state,leased_until);
-- Do not create new mail or inbox jobs for earlier bookings. The separate P1
-- guest verification challenges and their encrypted envelopes are unchanged.
