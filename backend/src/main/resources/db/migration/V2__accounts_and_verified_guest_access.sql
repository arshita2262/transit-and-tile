CREATE TABLE users (
  user_id BIGINT AUTO_INCREMENT PRIMARY KEY,
  email_key VARCHAR(254) NOT NULL,
  display_name VARCHAR(120) NOT NULL,
  phone VARCHAR(25),
  password_hash VARCHAR(255) NOT NULL,
  role VARCHAR(24) NOT NULL DEFAULT 'CUSTOMER',
  state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  version BIGINT NOT NULL DEFAULT 0,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  CONSTRAINT uk_users_email_key UNIQUE (email_key),
  CONSTRAINT chk_users_role CHECK (role IN ('CUSTOMER', 'PLATFORM_ADMIN')),
  CONSTRAINT chk_users_state CHECK (state IN ('ACTIVE', 'DISABLED'))
);

ALTER TABLE booking ADD COLUMN user_id BIGINT NULL;
ALTER TABLE booking ADD COLUMN request_key CHAR(64) NULL;
ALTER TABLE booking ADD COLUMN request_hash CHAR(64) NULL;
ALTER TABLE booking ADD CONSTRAINT fk_booking_user FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE booking ADD CONSTRAINT uk_booking_request_key UNIQUE (request_key);
CREATE INDEX idx_booking_owned_history ON booking (user_id, check_in, booking_id);

CREATE TABLE guest_challenge (
  challenge_id BIGINT AUTO_INCREMENT PRIMARY KEY,
  booking_id BIGINT NOT NULL,
  public_id CHAR(36) NOT NULL,
  purpose VARCHAR(8) NOT NULL,
  binding_hash CHAR(64) NOT NULL,
  code_mac BINARY(32) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  used_at DATETIME(6),
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  CONSTRAINT fk_guest_challenge_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
  CONSTRAINT uk_guest_challenge_identifier UNIQUE (public_id),
  CONSTRAINT chk_guest_challenge_purpose CHECK (purpose IN ('ACCESS','CANCEL'))
);
CREATE INDEX idx_guest_booking_purpose ON guest_challenge (booking_id, purpose, expires_at);

CREATE TABLE guest_mail_outbox (
  challenge_id BIGINT PRIMARY KEY,
  envelope VARBINARY(128),
  next_attempt_at DATETIME(6) NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  state VARCHAR(12) NOT NULL DEFAULT 'QUEUED',
  CONSTRAINT fk_outbox_challenge FOREIGN KEY (challenge_id) REFERENCES guest_challenge(challenge_id),
  CONSTRAINT chk_outbox_state CHECK (state IN ('QUEUED','SENDING','SENT','EXPIRED','FAILED'))
);
CREATE INDEX idx_guest_mail_due ON guest_mail_outbox (state, next_attempt_at);
